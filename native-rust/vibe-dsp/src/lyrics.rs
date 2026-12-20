//! Zero-dependency lyrics parsing engine (single-pass entity decoder, Enhanced A2 LRC,
//! Apple TTML non-DOM scanner, syllable word merging, duet alignment, and instrumental gaps).
//!
//! Eliminates JVM Xerces vs. Android Expat DOM attribute-prefix divergence, regex backtracking,
//! and astral-codepoint truncation when decoding numeric HTML/XML entities.

pub const MIN_GAP_MS: i64 = 4_000;
const TAIL_MS: i64 = 800;
const MOSTLY_RIGHT: f32 = 0.85;
const GROUP_AGENT: &str = "v1000";
const OTHER_AGENT: &str = "v2000";

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Alignment {
    Start,
    End,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Syllable {
    pub start_ms: i64,
    pub end_ms: i64,
    pub start_char: usize,
    pub end_char: usize,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Word {
    pub start_ms: i64,
    pub end_ms: i64,
    pub text: String,
    pub syllables: Vec<Syllable>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Line {
    pub time_ms: i64,
    pub text: String,
    pub words: Vec<Word>,
    pub sung_until_ms: Option<i64>,
    pub background: Option<Box<Line>>,
    pub alignment: Alignment,
}

impl Line {
    fn has_known_end(&self) -> bool {
        !self.words.is_empty() || self.sung_until_ms.is_some()
    }

    fn end_ms(&self) -> i64 {
        let lead = self
            .words
            .last()
            .map(|w| w.end_ms)
            .or(self.sung_until_ms)
            .unwrap_or(self.time_ms);
        self.background
            .as_ref()
            .map(|bg| lead.max(bg.end_ms()))
            .unwrap_or(lead)
    }
}

/// Single-pass HTML/XML entity decoder preventing double-decoding (`&amp;#x27;` -> `&#x27;`)
/// and validating numeric codepoints via `char::from_u32` so astral symbols survive intact.
pub fn decode_entities(input: &str) -> String {
    if !input.contains('&') {
        return input.to_string();
    }
    let bytes = input.as_bytes();
    let mut out = String::with_capacity(input.len());
    let mut i = 0usize;
    while i < bytes.len() {
        if bytes[i] == b'&' {
            if let Some(semi_rel) = input[i..].find(';').filter(|&r| r <= 12) {
                let entity = &input[i + 1..i + semi_rel];
                let decoded: Option<String> = if let Some(hex) = entity.strip_prefix("#x").or_else(|| entity.strip_prefix("#X")) {
                    u32::from_str_radix(hex, 16)
                        .ok()
                        .and_then(char::from_u32)
                        .map(|c| c.to_string())
                } else if let Some(dec) = entity.strip_prefix('#') {
                    dec.parse::<u32>()
                        .ok()
                        .and_then(char::from_u32)
                        .map(|c| c.to_string())
                } else {
                    match entity {
                        "apos" => Some("'".to_string()),
                        "quot" => Some("\"".to_string()),
                        "nbsp" => Some(" ".to_string()),
                        "lt" => Some("<".to_string()),
                        "gt" => Some(">".to_string()),
                        "amp" => Some("&".to_string()),
                        _ => None,
                    }
                };
                if let Some(val) = decoded {
                    out.push_str(&val);
                    i += semi_rel + 1;
                    continue;
                }
            }
        }
        if let Some(ch) = input[i..].chars().next() {
            out.push(ch);
            i += ch.len_utf8();
        } else {
            break;
        }
    }
    out
}

#[derive(Clone, Debug)]
struct TimedRun {
    start_ms: i64,
    end_ms: i64,
    raw: String,
}

fn is_unspaced_script(c: char) -> bool {
    matches!(
        c,
        '\u{3400}'..='\u{9FFF}'
            | '\u{3040}'..='\u{30FF}'
            | '\u{3000}'..='\u{303F}'
            | '\u{FF00}'..='\u{FFEF}'
            | '\u{0E00}'..='\u{0E7F}'
    )
}

fn normalize_syllables(mut parts: Vec<Syllable>, char_len: usize) -> Vec<Syllable> {
    parts.retain(|p| p.end_char > p.start_char && p.start_char < char_len);
    parts.sort_by_key(|p| p.start_char);
    if parts.len() < 2 {
        return Vec::new();
    }
    let count = parts.len();
    let mut out = Vec::with_capacity(count);
    for i in 0..count {
        let start_char = if i == 0 { 0 } else { parts[i].start_char };
        let end_char = if i + 1 < count {
            parts[i + 1].start_char
        } else {
            char_len
        };
        out.push(Syllable {
            start_ms: parts[i].start_ms,
            end_ms: parts[i].end_ms.max(parts[i].start_ms),
            start_char,
            end_char,
        });
    }
    out
}

fn utf16_len(s: &str) -> usize {
    s.encode_utf16().count()
}

fn words_from_runs(runs: &[TimedRun], spacing_is_explicit: bool) -> Vec<Word> {
    let glue = spacing_is_explicit || runs.iter().any(|r| r.raw.chars().any(char::is_whitespace));
    let mut words = Vec::new();
    let mut current = String::new();
    let mut parts: Vec<Syllable> = Vec::new();
    let mut start_ms = 0i64;
    let mut end_ms = 0i64;

    let flush = |words: &mut Vec<Word>,
                 current: &mut String,
                 parts: &mut Vec<Syllable>,
                 start_ms: i64,
                 end_ms: i64| {
        if !current.is_empty() {
            let char_len = utf16_len(current);
            let syllables = normalize_syllables(std::mem::take(parts), char_len);
            words.push(Word {
                start_ms,
                end_ms: end_ms.max(start_ms),
                text: std::mem::take(current),
                syllables,
            });
        } else {
            parts.clear();
        }
    };

    for run in runs {
        let content = run.raw.trim();
        if content.is_empty() {
            flush(&mut words, &mut current, &mut parts, start_ms, end_ms);
            continue;
        }
        let first_raw_ws = run.raw.chars().next().is_some_and(char::is_whitespace);
        let last_raw_ws = run.raw.chars().last().is_some_and(char::is_whitespace);
        let last_cur_unspaced = current.chars().last().is_some_and(is_unspaced_script);
        let first_content_unspaced = content.chars().next().is_some_and(is_unspaced_script);
        let joins = glue
            && !current.is_empty()
            && !first_raw_ws
            && !last_cur_unspaced
            && !first_content_unspaced;
        if !joins {
            flush(&mut words, &mut current, &mut parts, start_ms, end_ms);
        }
        if current.is_empty() {
            start_ms = run.start_ms;
            end_ms = run.start_ms;
        }
        let from = utf16_len(&current);
        current.push_str(content);
        let to = utf16_len(&current);
        let run_end = run.end_ms.max(run.start_ms);
        parts.push(Syllable {
            start_ms: run.start_ms,
            end_ms: run_end,
            start_char: from,
            end_char: to,
        });
        end_ms = end_ms.max(run_end);
        if !glue || last_raw_ws {
            flush(&mut words, &mut current, &mut parts, start_ms, end_ms);
        }
    }
    flush(&mut words, &mut current, &mut parts, start_ms, end_ms);
    words
}

fn with_instrumental_gaps(lines: Vec<Line>) -> Vec<Line> {
    if lines.is_empty() {
        return lines;
    }
    let mut out = Vec::with_capacity(lines.len() + 4);
    if lines[0].time_ms >= MIN_GAP_MS {
        out.push(Line {
            time_ms: 0,
            text: String::new(),
            words: Vec::new(),
            sung_until_ms: None,
            background: None,
            alignment: Alignment::Start,
        });
    }
    for i in 0..lines.len() {
        let next_time = lines.get(i + 1).map(|l| l.time_ms);
        let line = lines[i].clone();
        let has_end = line.has_known_end();
        let end_ms = line.end_ms();
        let line_time = line.time_ms;
        out.push(line);
        if let Some(nt) = next_time {
            if has_end && nt - end_ms >= MIN_GAP_MS && end_ms > line_time {
                out.push(Line {
                    time_ms: end_ms,
                    text: String::new(),
                    words: Vec::new(),
                    sung_until_ms: None,
                    background: None,
                    alignment: Alignment::Start,
                });
            }
        }
    }
    out
}

fn line_alignments(singers: &[Option<String>], types: &[(String, String)]) -> Vec<Alignment> {
    let mut left = true;
    let mut last_voice: Option<&str> = None;
    let mut rightward = 0usize;
    let mut placed = 0usize;

    let mut sides = Vec::with_capacity(singers.len());
    for singer_opt in singers {
        let Some(singer) = singer_opt.as_deref().filter(|s| !s.is_empty()) else {
            sides.push(Alignment::Start);
            continue;
        };
        let agent_type = types
            .iter()
            .find(|(id, _)| id == singer)
            .map(|(_, t)| t.as_str())
            .unwrap_or(match singer {
                GROUP_AGENT => "group",
                OTHER_AGENT => "other",
                _ => "person",
            });
        placed += 1;
        if agent_type == "group" {
            sides.push(Alignment::Start);
            continue;
        }
        if last_voice.is_none() {
            left = agent_type != "other";
        } else if last_voice != Some(singer) {
            left = !left;
        }
        last_voice = Some(singer);
        if !left {
            rightward += 1;
        }
        sides.push(if left { Alignment::Start } else { Alignment::End });
    }

    if placed == 0 || (rightward as f32 / placed as f32) < MOSTLY_RIGHT {
        sides
    } else {
        sides
            .into_iter()
            .map(|a| match a {
                Alignment::Start => Alignment::End,
                Alignment::End => Alignment::Start,
            })
            .collect()
    }
}

/// Parses an LRC timestamp body (`mm:ss.xx` or `mm:ss:xxx`) starting at `s[0]`.
/// Returns `(ms, consumed_bytes)`.
fn parse_lrc_stamp(s: &str) -> Option<(i64, usize)> {
    let bytes = s.as_bytes();
    let mut i = 0usize;
    let min_start = i;
    while i < bytes.len() && bytes[i].is_ascii_digit() && i - min_start < 3 {
        i += 1;
    }
    if i == min_start || i >= bytes.len() || bytes[i] != b':' {
        return None;
    }
    let minutes: i64 = s[min_start..i].parse().ok()?;
    i += 1;
    if i + 3 > bytes.len() || !bytes[i].is_ascii_digit() || !bytes[i + 1].is_ascii_digit() {
        return None;
    }
    let seconds: i64 = s[i..i + 2].parse().ok()?;
    i += 2;
    if bytes[i] != b'.' && bytes[i] != b':' {
        return None;
    }
    i += 1;
    let frac_start = i;
    while i < bytes.len() && bytes[i].is_ascii_digit() && i - frac_start < 3 {
        i += 1;
    }
    let frac_len = i - frac_start;
    if frac_len != 2 && frac_len != 3 {
        return None;
    }
    let raw_frac: i64 = s[frac_start..i].parse().ok()?;
    let frac_ms = if frac_len == 3 { raw_frac } else { raw_frac * 10 };
    Some((minutes * 60_000 + seconds * 1_000 + frac_ms, i))
}

/// Parses Enhanced ("A2") word-timed LRC. Returns empty Vec if no word stamps exist.
pub fn parse_enhanced_lrc(lrc: &str) -> Vec<Line> {
    struct Row {
        time_ms: i64,
        stamps: Vec<(i64, String)>,
        plain: String,
    }

    let mut rows: Vec<Row> = Vec::new();
    for raw_line in lrc.lines() {
        let trimmed = raw_line.trim();
        let Some(rest) = trimmed.strip_prefix('[') else { continue };
        let Some((line_ms, used)) = parse_lrc_stamp(rest) else { continue };
        let Some(body) = rest.get(used..).and_then(|s| s.strip_prefix(']')) else {
            continue;
        };

        let mut stamps: Vec<(i64, String)> = Vec::new();
        let mut cursor = 0usize;
        while let Some(lt_rel) = body[cursor..].find('<') {
            let lt_pos = cursor + lt_rel;
            let after_lt = &body[lt_pos + 1..];
            if let Some((word_ms, stamp_used)) = parse_lrc_stamp(after_lt) {
                if let Some(after_gt) = after_lt.get(stamp_used..).and_then(|s| s.strip_prefix('>')) {
                    let text_len = after_gt.find('<').unwrap_or(after_gt.len());
                    let raw_text = &after_gt[..text_len];
                    stamps.push((word_ms, decode_entities(raw_text)));
                    cursor = lt_pos + 1 + stamp_used + 1 + text_len;
                    continue;
                }
            }
            cursor = lt_pos + 1;
        }

        rows.push(Row {
            time_ms: line_ms,
            stamps,
            plain: body.trim().to_string(),
        });
    }

    if rows.iter().all(|r| r.stamps.is_empty()) {
        return Vec::new();
    }
    rows.sort_by_key(|r| r.time_ms);

    let mut lines = Vec::with_capacity(rows.len());
    for i in 0..rows.len() {
        let row = &rows[i];
        if row.stamps.is_empty() {
            let text = decode_entities(&row.plain);
            if !text.is_empty() {
                lines.push(Line {
                    time_ms: row.time_ms,
                    text,
                    words: Vec::new(),
                    sung_until_ms: None,
                    background: None,
                    alignment: Alignment::Start,
                });
            }
            continue;
        }
        let last_start = row.stamps.last().map(|(t, _)| *t).unwrap_or(row.time_ms);
        let line_end = rows.get(i + 1).map(|r| r.time_ms).unwrap_or(last_start + TAIL_MS);
        let runs: Vec<TimedRun> = row
            .stamps
            .iter()
            .enumerate()
            .map(|(wi, (ws, txt))| {
                let we = row.stamps.get(wi + 1).map(|(nt, _)| *nt).unwrap_or(line_end);
                TimedRun {
                    start_ms: *ws,
                    end_ms: we,
                    raw: txt.clone(),
                }
            })
            .collect();
        let words = words_from_runs(&runs, false);
        if words.is_empty() {
            continue;
        }
        let time_ms = row.time_ms.min(words[0].start_ms);
        let text = words.iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" ");
        lines.push(Line {
            time_ms,
            text,
            words,
            sung_until_ms: None,
            background: None,
            alignment: Alignment::Start,
        });
    }

    with_instrumental_gaps(lines)
}

// ── Non-DOM TTML XML Scanner ─────────────────────────────────────────────────

/// Parses TTML clock values (`27.395`, `1:05.20`, `1:02:03.4`, `150ms`, `2.5s`) into ms.
pub fn parse_ttml_time(value: &str) -> Option<i64> {
    let raw = value.trim();
    if raw.is_empty() {
        return None;
    }
    if let Some(ms) = raw.strip_suffix("ms") {
        let v = ms.trim().parse::<f64>().ok()?;
        return if v.is_finite() { Some(v as i64) } else { None };
    }
    let stripped = raw.strip_suffix('s').unwrap_or(raw);
    let parts: Vec<&str> = stripped.split(':').collect();
    let seconds = match parts.len() {
        1 => parts[0].parse::<f64>().ok()?,
        2 => parts[0].parse::<f64>().ok()? * 60.0 + parts[1].parse::<f64>().ok()?,
        3 => {
            parts[0].parse::<f64>().ok()? * 3600.0
                + parts[1].parse::<f64>().ok()? * 60.0
                + parts[2].parse::<f64>().ok()?
        }
        _ => return None,
    };
    if seconds.is_finite() {
        Some((seconds * 1000.0) as i64)
    } else {
        None
    }
}

#[derive(Clone, Debug)]
struct XmlNode {
    tag: String,
    attrs: Vec<(String, String)>,
    children: Vec<XmlContent>,
}

#[derive(Clone, Debug)]
enum XmlContent {
    Element(XmlNode),
    Text(String),
}

impl XmlNode {
    fn attr(&self, name: &str) -> Option<&str> {
        if let Some((_, v)) = self.attrs.iter().find(|(k, _)| k == name) {
            return Some(v.as_str());
        }
        let local = name.split_once(':').map(|(_, l)| l).unwrap_or(name);
        self.attrs
            .iter()
            .find(|(k, _)| k == local || k.split_once(':').map(|(_, l)| l) == Some(local))
            .map(|(_, v)| v.as_str())
    }

    fn text_content(&self) -> String {
        let mut out = String::new();
        for ch in &self.children {
            match ch {
                XmlContent::Text(t) => out.push_str(t),
                XmlContent::Element(el) => out.push_str(&el.text_content()),
            }
        }
        out
    }

    fn has_timed_child(&self) -> bool {
        for ch in &self.children {
            if let XmlContent::Element(el) = ch {
                if el.attr("begin").is_some_and(|s| !s.is_empty()) || el.has_timed_child() {
                    return true;
                }
            }
        }
        false
    }
}

fn parse_xml_attrs(raw: &str) -> Vec<(String, String)> {
    let mut attrs = Vec::new();
    let bytes = raw.as_bytes();
    let mut i = 0usize;
    while i < bytes.len() {
        while i < bytes.len() && bytes[i].is_ascii_whitespace() {
            i += 1;
        }
        if i >= bytes.len() {
            break;
        }
        let name_start = i;
        while i < bytes.len() && !bytes[i].is_ascii_whitespace() && bytes[i] != b'=' && bytes[i] != b'/' {
            i += 1;
        }
        let name = raw[name_start..i].trim();
        while i < bytes.len() && bytes[i].is_ascii_whitespace() {
            i += 1;
        }
        if name.is_empty() || i >= bytes.len() || bytes[i] != b'=' {
            continue;
        }
        i += 1;
        while i < bytes.len() && bytes[i].is_ascii_whitespace() {
            i += 1;
        }
        if i >= bytes.len() {
            break;
        }
        let quote = bytes[i];
        if quote != b'"' && quote != b'\'' {
            continue;
        }
        i += 1;
        let val_start = i;
        while i < bytes.len() && bytes[i] != quote {
            i += 1;
        }
        let val = decode_entities(&raw[val_start..i]);
        if i < bytes.len() {
            i += 1;
        }
        attrs.push((name.to_string(), val));
    }
    attrs
}

/// Lightweight, non-resolving XML tree builder (rejects DOCTYPE/external entities safely).
fn parse_xml_tree(xml: &str) -> Vec<XmlNode> {
    let mut roots: Vec<XmlNode> = Vec::new();
    let mut stack: Vec<XmlNode> = Vec::new();
    let mut i = 0usize;
    let bytes = xml.as_bytes();
    while i < bytes.len() {
        if let Some(lt_rel) = xml[i..].find('<') {
            if lt_rel > 0 {
                let text = decode_entities(&xml[i..i + lt_rel]);
                if let Some(top) = stack.last_mut() {
                    top.children.push(XmlContent::Text(text));
                }
            }
            let lt = i + lt_rel;
            let rest = &xml[lt..];
            // Comments
            if rest.starts_with("<!--") {
                if let Some(end_rel) = rest.find("-->") {
                    i = lt + end_rel + 3;
                    continue;
                }
                break;
            }
            // Processing instructions / XML declaration
            if rest.starts_with("<?") {
                if let Some(end_rel) = rest.find("?>") {
                    i = lt + end_rel + 2;
                    continue;
                }
                break;
            }
            // Reject DOCTYPE / CDATA resolution safely
            if rest.starts_with("<!") {
                if let Some(end_rel) = rest.find('>') {
                    i = lt + end_rel + 1;
                    continue;
                }
                break;
            }
            // Find end of tag (respecting quoted attribute values)
            let mut j = lt + 1;
            let mut in_quote: Option<u8> = None;
            while j < bytes.len() {
                let b = bytes[j];
                if let Some(q) = in_quote {
                    if b == q {
                        in_quote = None;
                    }
                } else if b == b'"' || b == b'\'' {
                    in_quote = Some(b);
                } else if b == b'>' {
                    break;
                }
                j += 1;
            }
            if j >= bytes.len() {
                break;
            }
            let inner = xml[lt + 1..j].trim();
            i = j + 1;

            if let Some(close_name) = inner.strip_prefix('/') {
                let target = close_name.trim();
                if let Some(pos) = stack.iter().rposition(|n| n.tag == target) {
                    let completed = stack.drain(pos..).next();
                    if let Some(node) = completed {
                        if let Some(parent) = stack.last_mut() {
                            parent.children.push(XmlContent::Element(node));
                        } else {
                            roots.push(node);
                        }
                    }
                }
                continue;
            }

            let (tag_content, self_closing) = if let Some(stripped) = inner.strip_suffix('/') {
                (stripped.trim(), true)
            } else {
                (inner, false)
            };
            let split_idx = tag_content
                .find(|c: char| c.is_ascii_whitespace())
                .unwrap_or(tag_content.len());
            let tag = tag_content[..split_idx].to_string();
            let attrs = parse_xml_attrs(&tag_content[split_idx..]);
            let node = XmlNode {
                tag,
                attrs,
                children: Vec::new(),
            };
            if self_closing {
                if let Some(parent) = stack.last_mut() {
                    parent.children.push(XmlContent::Element(node));
                } else {
                    roots.push(node);
                }
            } else {
                stack.push(node);
            }
        } else {
            break;
        }
    }
    while let Some(node) = stack.pop() {
        if let Some(parent) = stack.last_mut() {
            parent.children.push(XmlContent::Element(node));
        } else {
            roots.push(node);
        }
    }
    roots
}

fn collect_elements<'a>(node: &'a XmlNode, target: &str, out: &mut Vec<&'a XmlNode>) {
    let local = node.tag.split_once(':').map(|(_, l)| l).unwrap_or(&node.tag);
    if node.tag == target || local == target {
        out.push(node);
    }
    for ch in &node.children {
        if let XmlContent::Element(el) = ch {
            collect_elements(el, target, out);
        }
    }
}

enum Piece {
    Text(String),
    Timed { text: String, start: i64, end: i64 },
}

fn collect_pieces(node: &XmlNode, out: &mut Vec<Piece>, backing: &mut Vec<Piece>) {
    for ch in &node.children {
        match ch {
            XmlContent::Element(el) => {
                let role = el.attr("ttm:role").unwrap_or("");
                if role == "x-translation" || role == "x-roman" {
                    continue;
                }
                let begin = el.attr("begin").and_then(parse_ttml_time);
                let end = el.attr("end").and_then(parse_ttml_time);
                if let (Some(b), Some(e)) = (begin, end) {
                    if !el.has_timed_child() {
                        let piece = Piece::Timed {
                            text: el.text_content(),
                            start: b,
                            end: e,
                        };
                        if role == "x-bg" {
                            backing.push(piece);
                        } else {
                            out.push(piece);
                        }
                        continue;
                    }
                }
                if role == "x-bg" {
                    let mut bg_temp = Vec::new();
                    collect_pieces(el, backing, &mut bg_temp);
                    backing.extend(bg_temp);
                } else {
                    collect_pieces(el, out, backing);
                }
            }
            XmlContent::Text(t) => {
                if !t.is_empty() {
                    out.push(Piece::Text(t.clone()));
                }
            }
        }
    }
}

fn merge_ttml_pieces(pieces: &[Piece]) -> Vec<Word> {
    let mut words = Vec::new();
    let mut current = String::new();
    let mut syllables: Vec<Syllable> = Vec::new();
    let mut start = 0i64;
    let mut end = 0i64;
    let mut timed = false;

    let flush = |words: &mut Vec<Word>,
                 current: &mut String,
                 syllables: &mut Vec<Syllable>,
                 timed: &mut bool,
                 start: i64,
                 end: i64| {
        let trimmed = current.trim().to_string();
        current.clear();
        if !trimmed.is_empty() && *timed {
            let norm = normalize_syllables(std::mem::take(syllables), utf16_len(&trimmed));
            words.push(Word {
                start_ms: start,
                end_ms: end.max(start),
                text: trimmed,
                syllables: norm,
            });
        } else {
            syllables.clear();
        }
        *timed = false;
    };

    for piece in pieces {
        match piece {
            Piece::Text(t) => {
                if t.trim().is_empty() {
                    flush(&mut words, &mut current, &mut syllables, &mut timed, start, end);
                } else if timed {
                    current.push_str(t);
                }
            }
            Piece::Timed { text, start: ps, end: pe } => {
                if text.trim().is_empty() {
                    continue;
                }
                if text.chars().next().is_some_and(char::is_whitespace) {
                    flush(&mut words, &mut current, &mut syllables, &mut timed, start, end);
                }
                if current.is_empty() {
                    start = *ps;
                }
                let from = utf16_len(&current);
                current.push_str(text.trim());
                let to = utf16_len(&current);
                syllables.push(Syllable {
                    start_ms: *ps,
                    end_ms: *pe,
                    start_char: from,
                    end_char: to,
                });
                end = *pe;
                timed = true;
                if text.chars().last().is_some_and(char::is_whitespace) {
                    flush(&mut words, &mut current, &mut syllables, &mut timed, start, end);
                }
            }
        }
    }
    flush(&mut words, &mut current, &mut syllables, &mut timed, start, end);
    words
}

/// Parses Apple Music TTML lyrics with full cross-runtime attribute parity.
pub fn parse_ttml(ttml: &str) -> Vec<Line> {
    let roots = parse_xml_tree(ttml);
    let mut agent_nodes = Vec::new();
    let mut p_nodes = Vec::new();
    for root in &roots {
        collect_elements(root, "agent", &mut agent_nodes);
        collect_elements(root, "p", &mut p_nodes);
    }

    let mut agent_types: Vec<(String, String)> = Vec::new();
    for agent in agent_nodes {
        if let (Some(id), Some(t)) = (agent.attr("xml:id"), agent.attr("type")) {
            if !id.is_empty() && !t.is_empty() {
                agent_types.push((id.to_string(), t.to_string()));
            }
        }
    }

    let mut sung: Vec<(Line, Option<String>)> = Vec::new();
    for p in p_nodes {
        let mut lead_pieces = Vec::new();
        let mut bg_pieces = Vec::new();
        collect_pieces(p, &mut lead_pieces, &mut bg_pieces);
        let words = merge_ttml_pieces(&lead_pieces);
        let bg_words = merge_ttml_pieces(&bg_pieces);
        let background = if bg_words.is_empty() {
            None
        } else {
            let text = bg_words.iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" ");
            Some(Box::new(Line {
                time_ms: bg_words[0].start_ms,
                text,
                words: bg_words,
                sung_until_ms: None,
                background: None,
                alignment: Alignment::Start,
            }))
        };

        let line = if words.is_empty() {
            let text = p.text_content().trim().to_string();
            let Some(begin) = p.attr("begin").and_then(parse_ttml_time) else {
                continue;
            };
            if text.is_empty() {
                continue;
            }
            let end = p
                .attr("end")
                .and_then(parse_ttml_time)
                .filter(|&e| e > begin);
            Line {
                time_ms: begin,
                text,
                words: Vec::new(),
                sung_until_ms: end,
                background: None,
                alignment: Alignment::Start,
            }
        } else {
            let begin = p
                .attr("begin")
                .and_then(parse_ttml_time)
                .unwrap_or(words[0].start_ms);
            let text = words.iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" ");
            Line {
                time_ms: begin.min(words[0].start_ms),
                text,
                words,
                sung_until_ms: None,
                background,
                alignment: Alignment::Start,
            }
        };
        let agent = p
            .attr("ttm:agent")
            .filter(|s| !s.is_empty())
            .map(ToString::to_string);
        sung.push((line, agent));
    }

    sung.sort_by_key(|(l, _)| l.time_ms);
    let singers: Vec<Option<String>> = sung.iter().map(|(_, a)| a.clone()).collect();
    let sides = line_alignments(&singers, &agent_types);
    let lines = sung
        .into_iter()
        .zip(sides)
        .map(|((mut line, _), side)| {
            line.alignment = side;
            line
        })
        .collect();
    with_instrumental_gaps(lines)
}

/// Encodes parsed lines into a compact binary wire buffer for zero-JSON JNI transfer.
///
/// Format (little-endian):
/// `[line_count: u32]` followed per line by:
/// `time_ms: i64, has_end: u8, sung_until_ms: i64, alignment: u8, text_len: u32, text_utf8,`
/// `word_count: u32, [words...], has_bg: u8, [optional bg line without nested bg]`.
pub fn encode_lines_binary(lines: &[Line]) -> Vec<u8> {
    let mut out = Vec::with_capacity(lines.len() * 64 + 4);
    out.extend_from_slice(&(lines.len() as u32).to_le_bytes());
    for line in lines {
        encode_line(line, &mut out, true);
    }
    out
}

fn encode_line(line: &Line, out: &mut Vec<u8>, allow_bg: bool) {
    out.extend_from_slice(&line.time_ms.to_le_bytes());
    match line.sung_until_ms {
        Some(end) => {
            out.push(1);
            out.extend_from_slice(&end.to_le_bytes());
        }
        None => {
            out.push(0);
            out.extend_from_slice(&0i64.to_le_bytes());
        }
    }
    out.push(match line.alignment {
        Alignment::Start => 0,
        Alignment::End => 1,
    });
    let tb = line.text.as_bytes();
    out.extend_from_slice(&(tb.len() as u32).to_le_bytes());
    out.extend_from_slice(tb);
    out.extend_from_slice(&(line.words.len() as u32).to_le_bytes());
    for w in &line.words {
        out.extend_from_slice(&w.start_ms.to_le_bytes());
        out.extend_from_slice(&w.end_ms.to_le_bytes());
        let wb = w.text.as_bytes();
        out.extend_from_slice(&(wb.len() as u32).to_le_bytes());
        out.extend_from_slice(wb);
        out.extend_from_slice(&(w.syllables.len() as u32).to_le_bytes());
        for s in &w.syllables {
            out.extend_from_slice(&s.start_ms.to_le_bytes());
            out.extend_from_slice(&s.end_ms.to_le_bytes());
            out.extend_from_slice(&(s.start_char as u32).to_le_bytes());
            out.extend_from_slice(&(s.end_char as u32).to_le_bytes());
        }
    }
    if allow_bg {
        if let Some(bg) = &line.background {
            out.push(1);
            encode_line(bg, out, false);
        } else {
            out.push(0);
        }
    } else {
        out.push(0);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn entity_decode_prevents_double_decode_and_keeps_astral() {
        assert_eq!(decode_entities("I&#x27;m &amp;#x27;here&apos;"), "I'm &#x27;here'");
        assert_eq!(decode_entities("&#x1F3B5;"), "🎵");
    }

    #[test]
    fn enhanced_lrc_parses_words_and_gaps() {
        let lrc = "[00:05.00]<00:05.00>I <00:05.20>been <00:05.50>try&#x27;na\n[00:12.00]<00:12.00>call";
        let lines = parse_enhanced_lrc(lrc);
        assert!(lines[0].text.is_empty()); // intro gap
        assert_eq!(lines[1].text, "I been try'na");
        assert_eq!(lines[1].words.len(), 3);
        assert!(!encode_lines_binary(&lines).is_empty());
    }

    #[test]
    fn ttml_handles_duet_bg_and_skips_translation() {
        let xml = r#"
        <tt><head><metadata>
          <ttm:agent xml:id="v1" type="person"/>
          <ttm:agent xml:id="v2" type="person"/>
        </metadata></head><body><div>
          <p begin="1.0s" ttm:agent="v1">
            <span begin="1.0s" end="1.4s">e</span><span begin="1.4s" end="2.0s">nough</span>
            <span ttm:role="x-translation">ignored</span>
            <span ttm:role="x-bg"><span begin="1.5s" end="2.5s">ooh</span></span>
          </p>
          <p begin="3.0s" ttm:agent="v2"><span begin="3.0s" end="4.0s">hey</span></p>
        </div></body></tt>"#;
        let lines = parse_ttml(xml);
        assert_eq!(lines.len(), 2);
        assert_eq!(lines[0].text, "enough");
        assert_eq!(lines[0].words[0].syllables.len(), 2);
        assert_eq!(lines[0].background.as_ref().unwrap().text, "ooh");
        assert_eq!(lines[0].alignment, Alignment::Start);
        assert_eq!(lines[1].alignment, Alignment::End);
    }

    #[test]
    fn unspaced_cjk_runs_stay_separate_words() {
        let runs = vec![
            TimedRun { start_ms: 0, end_ms: 200, raw: "夜".into() },
            TimedRun { start_ms: 200, end_ms: 400, raw: "に".into() },
        ];
        let words = words_from_runs(&runs, true);
        assert_eq!(words.len(), 2);
    }
}
