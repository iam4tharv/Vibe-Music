//! Fuzzy track matching, title parsing, version symmetry, artist credit scoring,
//! and Hepburn kana-to-romaji transliteration.
//!
//! Callers pass strings after Unicode NFKC normalization (handled cleanly on the Kotlin
//! boundary with an ASCII fast-path so this crate keeps zero extra Unicode-table dependencies).

const BASE: i32 = 100;
const ARTIST_EXACT: i32 = 25;
const ARTIST_SHARED: i32 = 10;
const CREDITS_DISAGREE: i32 = -30;
const CREDIT_OVERRIDE_SEC: i32 = 2;
const DURATION_TIGHT: i32 = 40;
const DURATION_LOOSE: i32 = 15;
const ALBUM_EXACT: i32 = 35;
const EXPLICIT_EXACT: i32 = 20;
const CONTEXT_SHARED: i32 = 20;
const DURATION_TIGHT_SEC: i32 = 3;
pub const DURATION_LIMIT_SEC: i32 = 30;
const VIDEO_DURATION_LIMIT_SEC: i32 = 90;

const VERSION_WORDS: &[&str] = &[
    "remix", "remixes", "rmx", "refix", "flip", "bootleg", "mashup", "medley",
    "live", "concert", "unplugged", "acoustic", "instrumental", "karaoke",
    "vocals", "vocal", "acapella", "acappella", "backing", "stems", "stem",
    "cover", "demo", "reprise", "remake", "rework", "extended", "edit",
    "version", "mix", "dub", "vip", "session", "sessions",
    "sped", "slowed", "reverb", "nightcore", "lofi", "orchestral", "symphonic",
    "part", "pt", "chapter",
    "カバー", "カラオケ", "リミックス", "ライブ", "アコースティック",
    "インスト", "バージョン", "歌ってみた", "踊ってみた", "弾いてみた",
    "翻唱", "现场", "混音", "커버", "라이브", "리믹스",
];

const TRAILING_TAKES: &[&str] = &[
    "instrumental", "karaoke", "acapella", "acappella", "remix", "rmx", "nightcore",
];

const NOVOCAL_TAKES: &[&str] = &[
    "instrumental", "karaoke", "acapella", "acappella", "backing", "stems", "stem",
];

const NEUTRAL_SEGMENTS: &[&str] = &[
    "albumversion", "originalversion", "originalmix", "singleversion",
    "radioversion", "radioedit", "stereoversion", "monoversion",
    "studioversion", "fullversion", "standardversion", "explicitversion",
    "deluxeversion", "originaltrack",
];

const NOISE_WORDS: &[&str] = &[
    "official", "video", "audio", "lyrics", "lyric", "lyrical", "visualizer",
    "song", "songs", "full", "music", "the", "and", "from", "feat", "ft",
    "featuring", "with", "new", "latest", "free", "download", "remaster",
    "remastered", "explicit", "clean", "bonus", "track", "deluxe", "original",
    "album", "single", "hd", "hq", "4k", "mp3",
];

const ALBUM_NOISE_WORDS: &[&str] = &[
    "album", "deluxe", "edition", "expanded", "remaster", "remastered",
    "version", "explicit", "clean", "bonus", "anniversary",
];

const TRAILING_NOISE: &[&str] = &[
    "song", "songs", "video", "audio", "lyrics", "lyric", "lyrical",
    "official", "full", "hd", "hq", "4k", "mp3", "ost", "soundtrack",
];

pub struct MatchTarget<'a> {
    pub title: &'a str,
    pub artist: &'a str,
    pub duration_sec: Option<i32>,
    pub album: Option<&'a str>,
    pub is_explicit: Option<bool>,
    pub is_video: bool,
}

pub struct MatchCandidate<'a> {
    pub title: &'a str,
    pub artist: &'a str,
    pub duration_text: &'a str,
    pub album: Option<&'a str>,
    pub is_explicit: Option<bool>,
}

#[derive(Debug, Clone)]
pub struct TitleParts {
    pub words: Vec<String>,
    pub core: String,
    pub versions: Vec<String>, // sorted, deduped
    pub context: Vec<String>,  // sorted, deduped
}

fn contains_str(list: &[&str], s: &str) -> bool {
    list.iter().any(|&item| item == s)
}

fn normalize_pre_nfkc(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for c in text.to_lowercase().chars() {
        match c {
            '&' => out.push_str(" and "),
            '「' | '『' | '【' | '〈' | '《' | '〔' | '［' | '｛' => out.push('('),
            '」' | '』' | '】' | '〉' | '》' | '〕' | '］' | '｝' => out.push(')'),
            _ => out.push(c),
        }
    }
    out
}

fn is_word_sep(c: char) -> bool {
    c.is_whitespace() || matches!(c, '.' | '·' | '~' | '〜')
}

fn keep_alnum(s: &str) -> String {
    s.chars().filter(|c| c.is_alphanumeric()).collect()
}

fn split_clean_words(s: &str) -> Vec<String> {
    s.split(is_word_sep)
        .map(keep_alnum)
        .filter(|w| !w.is_empty())
        .collect()
}

fn is_cjk_char(c: char) -> bool {
    matches!(
        c,
        '\u{3040}'..='\u{309F}' // Hiragana
            | '\u{30A0}'..='\u{30FF}' // Katakana
            | '\u{4E00}'..='\u{9FFF}' // CJK Unified Ideographs
            | '\u{AC00}'..='\u{D7AF}' // Hangul Syllables
    )
}

fn is_cjk_punct(c: char) -> bool {
    c.is_whitespace()
        || c.is_ascii_punctuation()
        || matches!(c, '・' | '～' | '〜' | 'ー' | '-' | '–' | '—' | '　' | '、' | '。' | '！' | '？')
}

fn strip_innermost_brackets(text: &str) -> (String, Vec<String>) {
    let mut cur = text.to_string();
    let mut extracted = Vec::new();
    for _ in 0..3 {
        let mut next = String::with_capacity(cur.len());
        let mut changed = false;
        let chars: Vec<char> = cur.chars().collect();
        let mut i = 0usize;
        while i < chars.len() {
            let c = chars[i];
            if c == '(' || c == '[' {
                let mut j = i + 1;
                let mut found = None;
                while j < chars.len() {
                    let cj = chars[j];
                    if cj == '(' || cj == '[' {
                        break;
                    }
                    if cj == ')' || cj == ']' {
                        found = Some(j);
                        break;
                    }
                    j += 1;
                }
                if let Some(close) = found {
                    let seg: String = chars[i + 1..close].iter().collect();
                    extracted.push(seg);
                    next.push(' ');
                    i = close + 1;
                    changed = true;
                    continue;
                }
            }
            next.push(c);
            i += 1;
        }
        cur = next;
        if !changed {
            break;
        }
    }
    if let Some(open) = cur.find(|c| c == '(' || c == '[') {
        extracted.push(cur[open..].to_string());
        cur.truncate(open);
    }
    (cur, extracted)
}

fn find_dash_separator(text: &str) -> Option<(usize, usize)> {
    let chars: Vec<(usize, char)> = text.char_indices().collect();
    let mut i = 0usize;
    while i < chars.len() {
        if chars[i].1.is_whitespace() {
            let start = chars[i].0;
            while i < chars.len() && chars[i].1.is_whitespace() {
                i += 1;
            }
            let d_start = i;
            while i < chars.len() && matches!(chars[i].1, '-' | '–' | '—' | '|') {
                i += 1;
            }
            if i > d_start && i < chars.len() && chars[i].1.is_whitespace() {
                while i < chars.len() && chars[i].1.is_whitespace() {
                    i += 1;
                }
                let end = if i < chars.len() { chars[i].0 } else { text.len() };
                return Some((start, end));
            }
        } else {
            i += 1;
        }
    }
    None
}

fn strip_featuring(text: &str) -> String {
    let lower_words = ["feat", "ft", "featuring", "with"];
    let mut idx = 0usize;
    let bytes = text.as_bytes();
    while idx < bytes.len() {
        let ch_start = idx;
        if let Some(ch) = text[idx..].chars().next() {
            let prev_is_word = ch_start > 0
                && text[..ch_start].chars().last().is_some_and(char::is_alphanumeric);
            if !prev_is_word && ch.is_ascii_alphabetic() {
                let mut end = idx;
                while end < bytes.len() && bytes[end].is_ascii_alphanumeric() {
                    end += 1;
                }
                let word = &text[idx..end];
                if contains_str(&lower_words, word) {
                    return text[..idx].to_string();
                }
                idx = end;
                continue;
            }
            idx += ch.len_utf8();
        } else {
            break;
        }
    }
    text.to_string()
}

fn classify_segment(seg: &str, versions: &mut Vec<String>, context: &mut Vec<String>) {
    let words = split_clean_words(seg);
    if words.is_empty() {
        return;
    }
    let joined = words.join("");
    if contains_str(NEUTRAL_SEGMENTS, &joined) {
        return;
    }
    let marks: Vec<String> = words
        .iter()
        .filter(|w| contains_str(VERSION_WORDS, w))
        .cloned()
        .collect();
    if !marks.is_empty() {
        versions.extend(marks);
        return;
    }
    for w in words {
        if w.chars().count() > 2 && !contains_str(NOISE_WORDS, &w) {
            context.push(w);
        }
    }
}

fn is_artist_name(text: &str, artist: &str) -> bool {
    if artist.trim().is_empty() {
        return false;
    }
    let words = split_clean_words(text);
    if words.is_empty() {
        return false;
    }
    let credited = split_clean_words(&normalize_pre_nfkc(artist));
    words.iter().all(|w| credited.iter().any(|c| c == w))
}

fn has_filing_latin(text: &str) -> bool {
    split_clean_words(text).into_iter().any(|w| {
        w.chars().any(|c| c.is_ascii_lowercase() || c.is_ascii_digit())
            && !contains_str(VERSION_WORDS, &w)
            && !contains_str(NOISE_WORDS, &w)
            && !contains_str(TRAILING_NOISE, &w)
            && w != "and"
    })
}

pub fn parse_title(raw: &str, artist: &str) -> TitleParts {
    let mut versions = Vec::new();
    let mut context = Vec::new();
    let norm = normalize_pre_nfkc(raw);
    let (mut text, segs) = strip_innermost_brackets(&norm);
    for seg in segs {
        classify_segment(&seg, &mut versions, &mut context);
    }

    for _ in 0..3 {
        let Some((ds, de)) = find_dash_separator(&text) else {
            break;
        };
        let head = text[..ds].to_string();
        let tail = text[de..].to_string();
        text = if is_artist_name(&head, artist) {
            classify_segment(&head, &mut versions, &mut context);
            tail
        } else if !has_filing_latin(&head) && has_filing_latin(&tail) && !is_artist_name(&tail, artist) {
            classify_segment(&head, &mut versions, &mut context);
            tail
        } else {
            classify_segment(&tail, &mut versions, &mut context);
            head
        };
    }

    text = strip_featuring(&text);
    let contains_cjk = text.chars().any(is_cjk_char);

    let mut words: Vec<String> = split_clean_words(&text)
        .into_iter()
        .filter(|w| w != "and")
        .collect();
    while words.len() > 1 {
        let last = words[words.len() - 1].as_str();
        if contains_str(TRAILING_NOISE, last) {
            words.pop();
        } else if contains_str(TRAILING_TAKES, last) {
            if let Some(take) = words.pop() {
                versions.push(take);
            }
        } else {
            break;
        }
    }

    let core = if contains_cjk {
        text.chars().filter(|&c| !is_cjk_punct(c)).collect()
    } else {
        words.join("")
    };

    versions.sort();
    versions.dedup();
    context.sort();
    context.dedup();
    TitleParts { words, core, versions, context }
}

fn kana_base(c: char) -> Option<&'static str> {
    Some(match c {
        'あ' | 'ぁ' => "a", 'い' | 'ぃ' => "i", 'う' | 'ぅ' => "u", 'え' | 'ぇ' => "e", 'お' | 'ぉ' => "o",
        'か' | 'ゕ' => "ka", 'き' => "ki", 'く' => "ku", 'け' | 'ゖ' => "ke", 'こ' => "ko",
        'が' => "ga", 'ぎ' => "gi", 'ぐ' => "gu", 'げ' => "ge", 'ご' => "go",
        'さ' => "sa", 'し' => "shi", 'す' => "su", 'せ' => "se", 'そ' => "so",
        'ざ' => "za", 'じ' => "ji", 'ず' => "zu", 'ぜ' => "ze", 'ぞ' => "zo",
        'た' => "ta", 'ち' => "chi", 'つ' => "tsu", 'て' => "te", 'と' => "to",
        'だ' => "da", 'ぢ' => "ji", 'づ' => "zu", 'で' => "de", 'ど' => "do",
        'な' => "na", 'に' => "ni", 'ぬ' => "nu", 'ね' => "ne", 'の' => "no",
        'は' => "ha", 'ひ' => "hi", 'ふ' => "fu", 'へ' => "he", 'ほ' => "ho",
        'ば' => "ba", 'び' => "bi", 'ぶ' => "bu", 'べ' => "be", 'ぼ' => "bo",
        'ぱ' => "pa", 'ぴ' => "pi", 'ぷ' => "pu", 'ぺ' => "pe", 'ぽ' => "po",
        'ま' => "ma", 'み' => "mi", 'む' => "mu", 'め' => "me", 'も' => "mo",
        'や' | 'ゃ' => "ya", 'ゆ' | 'ゅ' => "yu", 'よ' | 'ょ' => "yo",
        'ら' => "ra", 'り' => "ri", 'る' => "ru", 'れ' => "re", 'ろ' => "ro",
        'わ' | 'ゎ' => "wa", 'を' => "wo", 'ん' => "n", 'ゔ' => "vu",
        _ => return None,
    })
}

fn fold_katakana(c: char) -> char {
    if ('\u{30A1}'..='\u{30F6}').contains(&c) {
        char::from_u32(c as u32 - 0x60).unwrap_or(c)
    } else {
        c
    }
}

fn small_vowel_or_y(c: char) -> Option<&'static str> {
    match fold_katakana(c) {
        'ゃ' => Some("ya"), 'ゅ' => Some("yu"), 'ょ' => Some("yo"),
        'ぁ' => Some("a"), 'ぃ' => Some("i"), 'ぅ' => Some("u"), 'ぇ' => Some("e"), 'ぉ' => Some("o"),
        _ => None,
    }
}

/// Hepburn transliteration for hiragana/katakana; all other characters pass through.
pub fn romaji_of(text: &str) -> String {
    let chars: Vec<char> = text.chars().collect();
    let mut out = String::with_capacity(text.len());
    let mut i = 0usize;
    let mut geminate = false;
    let mut last_vowel: Option<char> = None;

    let emit = |out: &mut String, geminate: &mut bool, last_vowel: &mut Option<char>, roma: &str| {
        if *geminate {
            *geminate = false;
            if roma.starts_with("ch") || roma.starts_with("ts") {
                out.push('t');
            } else if roma.starts_with("sh") {
                out.push('s');
            } else if let Some(first) = roma.chars().next() {
                out.push(first);
            }
        }
        out.push_str(roma);
        *last_vowel = roma
            .chars()
            .rev()
            .find(|c| matches!(c, 'a' | 'e' | 'i' | 'o' | 'u'));
    };

    while i < chars.len() {
        let c = fold_katakana(chars[i]);
        if c == 'っ' {
            geminate = true;
            i += 1;
        } else if c == 'ー' {
            if let Some(v) = last_vowel {
                out.push(v);
            }
            i += 1;
        } else if c == 'ん' {
            let next_first = chars
                .get(i + 1)
                .and_then(|&nc| kana_base(fold_katakana(nc)))
                .and_then(|b| b.chars().next());
            let nasal = if matches!(next_first, Some('b' | 'm' | 'p')) { "m" } else { "n" };
            emit(&mut out, &mut geminate, &mut last_vowel, nasal);
            i += 1;
        } else if let Some(base) = kana_base(c) {
            if let Some(small) = chars.get(i + 1).and_then(|&n1| small_vowel_or_y(n1)) {
                let cons = if base.starts_with("shi") {
                    "sh"
                } else if base.starts_with("chi") {
                    "ch"
                } else if base.starts_with("tsu") {
                    "ts"
                } else if base.starts_with("fu") {
                    "f"
                } else if base.starts_with("ji") {
                    "j"
                } else if base.starts_with("zu") {
                    "z"
                } else {
                    &base[..base.len().saturating_sub(1)]
                };
                let glide = if matches!(cons, "sh" | "ch" | "j") {
                    small.strip_prefix('y').unwrap_or(small)
                } else {
                    small
                };
                let mut combined = String::with_capacity(cons.len() + glide.len());
                combined.push_str(cons);
                combined.push_str(glide);
                emit(&mut out, &mut geminate, &mut last_vowel, &combined);
                i += 2;
            } else {
                emit(&mut out, &mut geminate, &mut last_vowel, base);
                i += 1;
            }
        } else {
            out.push(chars[i]);
            last_vowel = None;
            geminate = false;
            i += 1;
        }
    }
    out
}

pub fn seconds_of(text: &str) -> Option<i32> {
    let parts: Vec<&str> = text.trim().split(':').collect();
    if !(2..=3).contains(&parts.len()) {
        return None;
    }
    let mut total = 0i32;
    for p in parts {
        let n = p.trim().parse::<i32>().ok()?;
        total = total.checked_mul(60)?.checked_add(n)?;
    }
    (total > 0).then_some(total)
}

fn split_artists(norm: &str) -> Vec<Vec<String>> {
    let mut out = Vec::new();
    let mut cur = String::new();
    let flush = |cur: &mut String, out: &mut Vec<Vec<String>>| {
        let words: Vec<String> = split_clean_words(cur)
            .into_iter()
            .filter(|w| w.chars().count() > 1)
            .collect();
        if !words.is_empty() && !out.contains(&words) {
            out.push(words);
        }
        cur.clear();
    };
    for c in norm.chars() {
        if matches!(c, ',' | '&' | '/' | ';' | '·' | '|' | '、' | '，' | '×') {
            flush(&mut cur, &mut out);
        } else {
            cur.push(c);
        }
    }
    flush(&mut cur, &mut out);
    // Secondary pass splitting word-based separators ("and", "x", "vs", "feat", "ft", "featuring", "with")
    let mut refined = Vec::new();
    for group in out {
        let mut sub = Vec::new();
        for w in group {
            if matches!(w.as_str(), "and" | "vs" | "feat" | "ft" | "featuring" | "with") {
                if !sub.is_empty() && !refined.contains(&sub) {
                    refined.push(std::mem::take(&mut sub));
                } else {
                    sub.clear();
                }
            } else {
                sub.push(w);
            }
        }
        if !sub.is_empty() && !refined.contains(&sub) {
            refined.push(sub);
        }
    }
    refined
}

fn run_of(outer: &[String], inner: &[String]) -> bool {
    if inner.is_empty() || inner.len() > outer.len() {
        return false;
    }
    outer.windows(inner.len()).any(|w| w == inner)
}

fn artist_score(wanted: &str, got: &str) -> Option<i32> {
    let w_set = split_artists(&normalize_pre_nfkc(wanted));
    let g_set = split_artists(&normalize_pre_nfkc(got));
    if w_set.is_empty() || g_set.is_empty() {
        return Some(0);
    }
    let shared = w_set.iter().any(|w| g_set.iter().any(|g| run_of(w, g) || run_of(g, w)));
    if !shared {
        return None;
    }
    let exact = w_set.len() == g_set.len() && w_set.iter().all(|w| g_set.contains(w));
    Some(if exact { ARTIST_EXACT } else { ARTIST_SHARED })
}

fn album_key(value: Option<&str>) -> Option<String> {
    let norm = normalize_pre_nfkc(value?);
    let trimmed = norm.trim();
    if trimmed.is_empty() {
        return None;
    }
    let (stripped, _) = strip_innermost_brackets(trimmed);
    let joined: String = split_clean_words(&stripped)
        .into_iter()
        .filter(|w| !contains_str(ALBUM_NOISE_WORDS, w))
        .collect();
    (!joined.is_empty()).then_some(joined)
}

/// Scores a single candidate against `target`; returns `None` when not the same recording.
pub fn score_candidate(cand: &MatchCandidate<'_>, target: &MatchTarget<'_>) -> Option<i32> {
    let wanted = parse_title(target.title, target.artist);
    let got = parse_title(cand.title, cand.artist);
    if wanted.core.is_empty() || got.core.is_empty() {
        return None;
    }
    let title_match = if wanted.core == got.core || romaji_of(&wanted.core) == romaji_of(&got.core) {
        true
    } else if wanted.core.chars().count() <= 3 || got.core.chars().count() <= 3 {
        false
    } else {
        wanted.core.contains(&got.core) || got.core.contains(&wanted.core)
    };
    if !title_match {
        return None;
    }

    let album_marks = cand
        .album
        .filter(|s| !s.trim().is_empty())
        .map(|a| parse_title(a, "").versions)
        .unwrap_or_default();
    let mut effective_versions = got.versions.clone();
    for m in album_marks {
        if contains_str(NOVOCAL_TAKES, &m) || wanted.versions.contains(&m) {
            if !effective_versions.contains(&m) {
                effective_versions.push(m);
            }
        }
    }
    effective_versions.sort();
    if wanted.versions != effective_versions {
        return None;
    }

    let credited = artist_score(target.artist, cand.artist);
    let cand_dur = seconds_of(cand.duration_text);
    let duration_pts = match (target.duration_sec, cand_dur) {
        (Some(w), Some(g)) => {
            let drift = (w - g).abs();
            if drift > DURATION_LIMIT_SEC && credited.is_some() && drift <= VIDEO_DURATION_LIMIT_SEC {
                0
            } else if drift > DURATION_LIMIT_SEC {
                return None;
            } else if drift <= DURATION_TIGHT_SEC {
                DURATION_TIGHT
            } else {
                DURATION_LOOSE
            }
        }
        _ => 0,
    };

    let artist_pts = match credited {
        Some(p) => p,
        None => {
            let exact_runtime = match (target.duration_sec, cand_dur) {
                (Some(w), Some(g)) => (w - g).abs() <= CREDIT_OVERRIDE_SEC,
                _ => false,
            };
            if !target.is_video && exact_runtime {
                CREDITS_DISAGREE
            } else {
                return None;
            }
        }
    };

    let explicit_pts = match (target.is_explicit, cand.is_explicit) {
        (Some(w), Some(g)) if w != g => return None,
        (Some(_), Some(_)) => EXPLICIT_EXACT,
        _ => 0,
    };

    let album_pts = match (album_key(target.album), album_key(cand.album)) {
        (Some(w), Some(g)) if w == g => ALBUM_EXACT,
        _ => 0,
    };

    let ctx_pts = if wanted.context.iter().any(|c| got.context.contains(c)) {
        CONTEXT_SHARED
    } else {
        0
    };

    Some(BASE + artist_pts + duration_pts + album_pts + explicit_pts + ctx_pts)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn romaji_handles_katakana_geminate_long_vowel_and_nasal() {
        assert_eq!(romaji_of("コイコガレ"), "koikogare");
        assert_eq!(romaji_of("ロック"), "rokku");
        assert_eq!(romaji_of("ラーメン"), "raamen");
        assert_eq!(romaji_of("シンパイ"), "shimpai");
    }

    #[test]
    fn matches_packaged_title_and_rejects_version_mismatch() {
        let target = MatchTarget {
            title: "Paniyon Sa (From \"Satyamev Jayate\")",
            artist: "Atif Aslam",
            duration_sec: Some(236),
            album: None,
            is_explicit: None,
            is_video: false,
        };
        let good = MatchCandidate {
            title: "Paniyon Sa",
            artist: "Atif Aslam, Tulsi Kumar",
            duration_text: "3:56",
            album: Some("Satyamev Jayate"),
            is_explicit: None,
        };
        let remix = MatchCandidate {
            title: "Paniyon Sa (Remix)",
            artist: "Atif Aslam",
            duration_text: "3:56",
            album: None,
            is_explicit: None,
        };
        assert!(score_candidate(&good, &target).unwrap() > 140);
        assert!(score_candidate(&remix, &target).is_none());
    }

    #[test]
    fn instrumental_album_blocks_vocal_request() {
        let target = MatchTarget {
            title: "Kalyani",
            artist: "Artist",
            duration_sec: Some(200),
            album: None,
            is_explicit: None,
            is_video: false,
        };
        let inst = MatchCandidate {
            title: "Kalyani",
            artist: "Artist",
            duration_text: "3:20",
            album: Some("Kalyani (Instrumental Edition)"),
            is_explicit: None,
        };
        assert!(score_candidate(&inst, &target).is_none());
    }

    #[test]
    fn neutral_segment_does_not_reject_plain_title() {
        let target = MatchTarget {
            title: "Midnight (Album Version)",
            artist: "Band",
            duration_sec: Some(180),
            album: None,
            is_explicit: None,
            is_video: false,
        };
        let plain = MatchCandidate {
            title: "Midnight",
            artist: "Band",
            duration_text: "3:00",
            album: None,
            is_explicit: None,
        };
        assert!(score_candidate(&plain, &target).is_some());
    }
}
