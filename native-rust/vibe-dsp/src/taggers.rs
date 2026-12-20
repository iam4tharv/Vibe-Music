//! Checked-arithmetic binary media taggers for FLAC, MP4/M4A, and WebM/Matroska.
//!
//! Every parser validates bounds strictly with `checked_add`/`checked_sub` and returns
//! `None` on malformed, truncated, or unsupported layouts so callers leave the downloaded
//! file completely untouched rather than corrupting audio data.

const FLAC_MAGIC: &[u8; 4] = b"fLaC";
const FLAC_BLOCK_HEADER: usize = 4;
const FLAC_TYPE_STREAMINFO: u8 = 0;
const FLAC_TYPE_PADDING: u8 = 1;
const FLAC_TYPE_VORBIS_COMMENT: u8 = 4;
const FLAC_TYPE_PICTURE: u8 = 6;
const FLAC_MAX_BLOCK_BYTES: usize = (1 << 24) - 1;
const FLAC_PICTURE_FRONT_COVER: u32 = 3;
const FLAC_VENDOR: &str = "VibeMusic";

const MP4_MEAN: &str = "com.music.vibe";

const EBML_HEADER_ID: &[u8; 4] = &[0x1A, 0x45, 0xDF, 0xA3];
const SEGMENT_ID: &[u8; 4] = &[0x18, 0x53, 0x80, 0x67];
const ID_TAGS: &[u8; 4] = &[0x12, 0x54, 0xC3, 0x67];
const ID_TAG: &[u8; 2] = &[0x73, 0x73];
const ID_TARGETS: &[u8; 2] = &[0x63, 0xC0];
const ID_SIMPLETAG: &[u8; 2] = &[0x67, 0xC8];
const ID_TAGNAME: &[u8; 2] = &[0x45, 0xA3];
const ID_TAGSTRING: &[u8; 2] = &[0x44, 0x87];
const ID_ATTACHMENTS: &[u8; 4] = &[0x19, 0x41, 0xA4, 0x69];
const ID_ATTACHEDFILE: &[u8; 2] = &[0x61, 0xA7];
const ID_FILENAME: &[u8; 2] = &[0x46, 0x6E];
const ID_FILEDESCRIPTION: &[u8; 2] = &[0x46, 0x7E];
const ID_FILEMIMETYPE: &[u8; 2] = &[0x46, 0x60];
const ID_FILEDATA: &[u8; 2] = &[0x46, 0x5C];
const ID_FILEUID: &[u8; 2] = &[0x46, 0xAE];

/// Metadata input shared across all three containers.
pub struct TagMetadata<'a> {
    pub title: &'a str,
    pub artist: &'a str,
    pub album: Option<&'a str>,
    pub lyrics: Option<&'a str>,
    pub word_lyrics: Option<&'a str>,
    pub word_lyrics_field: &'a str,
    pub cover: Option<&'a [u8]>,
    pub cover_mime: &'a str,
    pub cover_is_png: bool,
}

/// Result of rewriting a FLAC file's metadata block chain without touching audio frames.
pub struct FlacRewrite {
    pub metadata: Vec<u8>,
    pub audio_start: usize,
}

#[derive(Clone, Copy)]
struct FlacBlock {
    block_type: u8,
    start: usize,
    length: usize,
}

/// Rewrites only the FLAC metadata prefix so streaming callers never copy 40 MB of audio frames.
pub fn tag_flac_header(head: &[u8], meta: &TagMetadata<'_>) -> Option<FlacRewrite> {
    if head.len() < FLAC_MAGIC.len() || &head[..FLAC_MAGIC.len()] != FLAC_MAGIC {
        return None;
    }

    let mut blocks = Vec::new();
    let mut offset = FLAC_MAGIC.len();
    loop {
        let header_end = offset.checked_add(FLAC_BLOCK_HEADER)?;
        if header_end > head.len() {
            return None;
        }
        let flags = head[offset];
        let length = ((head[offset + 1] as usize) << 16)
            | ((head[offset + 2] as usize) << 8)
            | (head[offset + 3] as usize);
        let start = header_end;
        let end = start.checked_add(length)?;
        if end > head.len() {
            return None;
        }
        blocks.push(FlacBlock {
            block_type: flags & 0x7F,
            start,
            length,
        });
        offset = end;
        if (flags & 0x80) != 0 {
            break;
        }
    }

    if blocks.first()?.block_type != FLAC_TYPE_STREAMINFO {
        return None;
    }

    let mut additions: Vec<(u8, Vec<u8>)> = Vec::new();
    if let Some(comment) = build_vorbis_comment(meta) {
        if comment.len() <= FLAC_MAX_BLOCK_BYTES {
            additions.push((FLAC_TYPE_VORBIS_COMMENT, comment));
        }
    }
    if let Some(cover) = meta.cover.filter(|c| !c.is_empty()) {
        let pic = build_flac_picture(cover, meta.cover_mime);
        if pic.len() <= FLAC_MAX_BLOCK_BYTES {
            additions.push((FLAC_TYPE_PICTURE, pic));
        }
    }
    if additions.is_empty() {
        return None;
    }

    let kept_count = blocks
        .iter()
        .filter(|b| {
            !matches!(
                b.block_type,
                FLAC_TYPE_PADDING | FLAC_TYPE_VORBIS_COMMENT | FLAC_TYPE_PICTURE
            )
        })
        .count();
    let total_blocks = kept_count.checked_add(additions.len())?;

    let extra_bytes: usize = additions.iter().map(|(_, p)| FLAC_BLOCK_HEADER + p.len()).sum();
    let mut out = Vec::with_capacity(offset.saturating_add(extra_bytes).saturating_add(16));
    out.extend_from_slice(FLAC_MAGIC);

    let mut emitted = 0usize;
    for block in blocks {
        if matches!(
            block.block_type,
            FLAC_TYPE_PADDING | FLAC_TYPE_VORBIS_COMMENT | FLAC_TYPE_PICTURE
        ) {
            continue;
        }
        emitted += 1;
        let is_last = emitted == total_blocks;
        write_flac_block(&mut out, block.block_type, is_last, &head[block.start..block.start + block.length]);
    }
    for (block_type, payload) in &additions {
        emitted += 1;
        let is_last = emitted == total_blocks;
        write_flac_block(&mut out, *block_type, is_last, payload);
    }

    Some(FlacRewrite {
        metadata: out,
        audio_start: offset,
    })
}

fn write_flac_block(out: &mut Vec<u8>, block_type: u8, is_last: bool, payload: &[u8]) {
    let header_byte = if is_last { block_type | 0x80 } else { block_type };
    let len = payload.len();
    out.push(header_byte);
    out.push(((len >> 16) & 0xFF) as u8);
    out.push(((len >> 8) & 0xFF) as u8);
    out.push((len & 0xFF) as u8);
    out.extend_from_slice(payload);
}

fn build_vorbis_comment(meta: &TagMetadata<'_>) -> Option<Vec<u8>> {
    let mut fields: Vec<String> = Vec::with_capacity(5);
    if !meta.title.trim().is_empty() {
        fields.push(format!("TITLE={}", meta.title));
    }
    if !meta.artist.trim().is_empty() {
        fields.push(format!("ARTIST={}", meta.artist));
    }
    if let Some(album) = meta.album.filter(|s| !s.trim().is_empty()) {
        fields.push(format!("ALBUM={album}"));
    }
    if let Some(lyrics) = meta.lyrics.filter(|s| !s.trim().is_empty()) {
        fields.push(format!("LYRICS={lyrics}"));
    }
    if let Some(words) = meta.word_lyrics.filter(|s| !s.trim().is_empty()) {
        if !meta.word_lyrics_field.is_empty() {
            fields.push(format!("{}={words}", meta.word_lyrics_field));
        }
    }
    if fields.is_empty() {
        return None;
    }

    let vendor = FLAC_VENDOR.as_bytes();
    let mut out = Vec::new();
    out.extend_from_slice(&(vendor.len() as u32).to_le_bytes());
    out.extend_from_slice(vendor);
    out.extend_from_slice(&(fields.len() as u32).to_le_bytes());
    for field in fields {
        let bytes = field.as_bytes();
        out.extend_from_slice(&(bytes.len() as u32).to_le_bytes());
        out.extend_from_slice(bytes);
    }
    // Intentionally NO trailing Vorbis framing bit (invalid in FLAC metadata blocks).
    Some(out)
}

fn build_flac_picture(cover: &[u8], mime: &str) -> Vec<u8> {
    let mime_bytes = mime.as_bytes();
    let mut out = Vec::with_capacity(cover.len().saturating_add(mime_bytes.len()).saturating_add(32));
    out.extend_from_slice(&FLAC_PICTURE_FRONT_COVER.to_be_bytes());
    out.extend_from_slice(&(mime_bytes.len() as u32).to_be_bytes());
    out.extend_from_slice(mime_bytes);
    for _ in 0..5 {
        out.extend_from_slice(&0u32.to_be_bytes());
    }
    out.extend_from_slice(&(cover.len() as u32).to_be_bytes());
    out.extend_from_slice(cover);
    out
}

// ── MP4 / M4A Tagger ─────────────────────────────────────────────────────────

#[derive(Clone, Copy)]
struct BoxRef {
    offset: usize,
    header_len: usize,
    size: usize,
    raw_size32: u32,
    box_type: [u8; 4],
}

impl BoxRef {
    #[inline]
    fn content_offset(self) -> usize {
        self.offset + self.header_len
    }

    #[inline]
    fn end(self) -> usize {
        self.offset + self.size
    }
}

/// Inserts an iTunes `udta/meta/ilst` atom at the end of `moov` and patches `stco`/`co64`
/// chunk offsets with strict overflow checks. Returns `None` if nothing should change or
/// the container layout is unrecognized/corrupt.
pub fn tag_mp4(bytes: &[u8], meta: &TagMetadata<'_>) -> Option<Vec<u8>> {
    let mut items: Vec<Vec<u8>> = Vec::new();
    // 0xA9 is ISO-8859-1 copyright sign required by iTunes text atoms.
    if !meta.title.trim().is_empty() {
        items.push(mp4_text_item(&[0xA9, b'n', b'a', b'm'], meta.title));
    }
    if !meta.artist.trim().is_empty() {
        items.push(mp4_text_item(&[0xA9, b'A', b'R', b'T'], meta.artist));
    }
    if let Some(album) = meta.album.filter(|s| !s.trim().is_empty()) {
        items.push(mp4_text_item(&[0xA9, b'a', b'l', b'b'], album));
    }
    if let Some(lyrics) = meta.lyrics.filter(|s| !s.trim().is_empty()) {
        items.push(mp4_text_item(&[0xA9, b'l', b'y', b'r'], lyrics));
    }
    if let Some(words) = meta.word_lyrics.filter(|s| !s.trim().is_empty()) {
        if !meta.word_lyrics_field.is_empty() {
            items.push(mp4_freeform_item(meta.word_lyrics_field, words));
        }
    }
    if let Some(cover) = meta.cover.filter(|c| !c.is_empty()) {
        let indicator: u32 = if meta.cover_is_png { 14 } else { 13 };
        items.push(mp4_box(b"covr", &mp4_data_atom(indicator, cover)));
    }
    if items.is_empty() {
        return None;
    }

    let top = parse_mp4_boxes(bytes, 0, bytes.len())?;
    let moov = top.into_iter().find(|b| &b.box_type == b"moov")?;
    let udta = build_mp4_udta(&items);
    let insert_at = moov.end();
    let delta = udta.len();
    let new_moov_size = (moov.size as u64).checked_add(delta as u64)?;
    if moov.raw_size32 != 0 && moov.header_len == 8 && new_moov_size > u32::MAX as u64 {
        return None;
    }

    let mut offset_boxes = Vec::new();
    if !collect_mp4_offset_boxes(bytes, moov, &mut offset_boxes) {
        return None;
    }

    // Validate all stco/co64 tables before allocating output.
    for b in &offset_boxes {
        let base = b.content_offset().checked_add(4)?;
        let count_end = base.checked_add(4)?;
        if count_end > b.end() {
            return None;
        }
        let count = read_u32_be(bytes, base)? as usize;
        let entry_bytes = if &b.box_type == b"stco" { 4usize } else { 8usize };
        let table_bytes = count.checked_mul(entry_bytes)?;
        if count_end.checked_add(table_bytes)? > b.end() {
            return None;
        }
        if &b.box_type == b"stco" {
            let mut p = count_end;
            for _ in 0..count {
                let off = read_u32_be(bytes, p)? as u64;
                if off >= insert_at as u64 && off.checked_add(delta as u64)? > u32::MAX as u64 {
                    return None;
                }
                p += 4;
            }
        }
    }

    let total_len = bytes.len().checked_add(delta)?;
    let mut out = Vec::with_capacity(total_len);
    out.extend_from_slice(&bytes[..insert_at]);
    if moov.raw_size32 != 0 {
        if moov.header_len == 16 {
            write_u64_be(&mut out, moov.offset + 8, new_moov_size)?;
        } else {
            write_u32_be(&mut out, moov.offset, new_moov_size as u32)?;
        }
    }

    for b in offset_boxes {
        let base = b.content_offset() + 4;
        let count = read_u32_be(&out, base)? as usize;
        let mut p = base + 4;
        if &b.box_type == b"stco" {
            for _ in 0..count {
                let off = read_u32_be(&out, p)? as u64;
                if off >= insert_at as u64 {
                    let patched = off.checked_add(delta as u64)?;
                    write_u32_be(&mut out, p, patched as u32)?;
                }
                p += 4;
            }
        } else {
            for _ in 0..count {
                let off = read_u64_be(&out, p)?;
                if off >= insert_at as u64 {
                    let patched = off.checked_add(delta as u64)?;
                    write_u64_be(&mut out, p, patched)?;
                }
                p += 8;
            }
        }
    }

    out.extend_from_slice(&udta);
    out.extend_from_slice(&bytes[insert_at..]);
    Some(out)
}

fn parse_mp4_boxes(bytes: &[u8], start: usize, end: usize) -> Option<Vec<BoxRef>> {
    if start > end || end > bytes.len() {
        return None;
    }
    let mut out = Vec::new();
    let mut pos = start;
    while pos.checked_add(8)? <= end {
        let size32 = read_u32_be(bytes, pos)?;
        let box_type = [bytes[pos + 4], bytes[pos + 5], bytes[pos + 6], bytes[pos + 7]];
        let (header_len, size64) = if size32 == 1 {
            if pos.checked_add(16)? > end {
                break;
            }
            (16usize, read_u64_be(bytes, pos + 8)?)
        } else if size32 == 0 {
            (8usize, (end - pos) as u64)
        } else {
            (8usize, size32 as u64)
        };
        if size64 < header_len as u64 {
            break;
        }
        let size = usize::try_from(size64).ok()?;
        let box_end = pos.checked_add(size)?;
        if box_end > end {
            break;
        }
        out.push(BoxRef {
            offset: pos,
            header_len,
            size,
            raw_size32: size32,
            box_type,
        });
        pos = box_end;
    }
    Some(out)
}

fn collect_mp4_offset_boxes(bytes: &[u8], b: BoxRef, out: &mut Vec<BoxRef>) -> bool {
    if &b.box_type == b"stco" || &b.box_type == b"co64" {
        out.push(b);
        return true;
    }
    if matches!(&b.box_type, b"moov" | b"trak" | b"mdia" | b"minf" | b"stbl") {
        let Some(children) = parse_mp4_boxes(bytes, b.content_offset(), b.end()) else {
            return false;
        };
        for child in children {
            if !collect_mp4_offset_boxes(bytes, child, out) {
                return false;
            }
        }
    }
    true
}

fn mp4_box(box_type: &[u8; 4], payload: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(8 + payload.len());
    out.extend_from_slice(&((8 + payload.len()) as u32).to_be_bytes());
    out.extend_from_slice(box_type);
    out.extend_from_slice(payload);
    out
}

fn mp4_data_atom(type_indicator: u32, payload: &[u8]) -> Vec<u8> {
    let mut body = Vec::with_capacity(8 + payload.len());
    body.extend_from_slice(&type_indicator.to_be_bytes());
    body.extend_from_slice(&0u32.to_be_bytes());
    body.extend_from_slice(payload);
    mp4_box(b"data", &body)
}

fn mp4_text_item(fourcc: &[u8; 4], text: &str) -> Vec<u8> {
    mp4_box(fourcc, &mp4_data_atom(1, text.as_bytes()))
}

fn mp4_freeform_item(name: &str, text: &str) -> Vec<u8> {
    let mut mean_body = Vec::with_capacity(4 + MP4_MEAN.len());
    mean_body.extend_from_slice(&0u32.to_be_bytes());
    mean_body.extend_from_slice(MP4_MEAN.as_bytes());
    let mean = mp4_box(b"mean", &mean_body);

    let mut name_body = Vec::with_capacity(4 + name.len());
    name_body.extend_from_slice(&0u32.to_be_bytes());
    name_body.extend_from_slice(name.as_bytes());
    let label = mp4_box(b"name", &name_body);

    let data = mp4_data_atom(1, text.as_bytes());
    let mut body = Vec::with_capacity(mean.len() + label.len() + data.len());
    body.extend_from_slice(&mean);
    body.extend_from_slice(&label);
    body.extend_from_slice(&data);
    mp4_box(b"----", &body)
}

fn build_mp4_udta(items: &[Vec<u8>]) -> Vec<u8> {
    let ilst_len: usize = items.iter().map(Vec::len).sum();
    let mut ilst_payload = Vec::with_capacity(ilst_len);
    for item in items {
        ilst_payload.extend_from_slice(item);
    }
    let ilst = mp4_box(b"ilst", &ilst_payload);

    let mut hdlr_body = [0u8; 25];
    hdlr_body[8..12].copy_from_slice(b"mdir");
    let hdlr = mp4_box(b"hdlr", &hdlr_body);

    let mut meta_body = Vec::with_capacity(4 + hdlr.len() + ilst.len());
    meta_body.extend_from_slice(&0u32.to_be_bytes());
    meta_body.extend_from_slice(&hdlr);
    meta_body.extend_from_slice(&ilst);
    let meta = mp4_box(b"meta", &meta_body);

    mp4_box(b"udta", &meta)
}

// ── WebM / Matroska Tagger ───────────────────────────────────────────────────

struct VintSize {
    value: u64,
    width: usize,
    is_unknown: bool,
}

/// Appends Matroska `Tags` and `Attachments` to a WebM container, widening a declared
/// `Segment` EBML VINT strictly in place without changing its byte width.
pub fn tag_webm(bytes: &[u8], meta: &TagMetadata<'_>) -> Option<Vec<u8>> {
    let tail = build_webm_tail(meta);
    if tail.is_empty() || bytes.len() < 16 || &bytes[..4] != EBML_HEADER_ID {
        return None;
    }

    let header_size = read_ebml_size(bytes, EBML_HEADER_ID.len())?;
    let header_len_usize = usize::try_from(header_size.value).ok()?;
    let segment_id_offset = EBML_HEADER_ID
        .len()
        .checked_add(header_size.width)?
        .checked_add(header_len_usize)?;
    if segment_id_offset.checked_add(SEGMENT_ID.len())? > bytes.len()
        || &bytes[segment_id_offset..segment_id_offset + SEGMENT_ID.len()] != SEGMENT_ID
    {
        return None;
    }

    let segment_size_offset = segment_id_offset + SEGMENT_ID.len();
    let segment_size = read_ebml_size(bytes, segment_size_offset)?;
    let segment_content_start = segment_size_offset.checked_add(segment_size.width)?;

    if segment_size.is_unknown {
        let mut out = Vec::with_capacity(bytes.len().checked_add(tail.len())?);
        out.extend_from_slice(bytes);
        out.extend_from_slice(&tail);
        return Some(out);
    }

    let declared_end = (segment_content_start as u64).checked_add(segment_size.value)?;
    if declared_end != bytes.len() as u64 {
        return None;
    }

    let new_size = segment_size.value.checked_add(tail.len() as u64)?;
    let max_for_width = (1u64 << (7 * segment_size.width)) - 2;
    if new_size > max_for_width {
        return None;
    }

    let mut out = Vec::with_capacity(bytes.len().checked_add(tail.len())?);
    out.extend_from_slice(bytes);
    out.extend_from_slice(&tail);
    write_ebml_vint(&mut out, segment_size_offset, new_size, segment_size.width)?;
    Some(out)
}

fn build_webm_tail(meta: &TagMetadata<'_>) -> Vec<u8> {
    let mut out = Vec::new();
    let mut simple = Vec::new();
    if !meta.title.trim().is_empty() {
        simple.push(webm_simple_tag("TITLE", meta.title));
    }
    if !meta.artist.trim().is_empty() {
        simple.push(webm_simple_tag("ARTIST", meta.artist));
    }
    if let Some(album) = meta.album.filter(|s| !s.trim().is_empty()) {
        simple.push(webm_simple_tag("ALBUM", album));
    }
    if let Some(lyrics) = meta.lyrics.filter(|s| !s.trim().is_empty()) {
        simple.push(webm_simple_tag("LYRICS", lyrics));
    }
    if let Some(words) = meta.word_lyrics.filter(|s| !s.trim().is_empty()) {
        if !meta.word_lyrics_field.is_empty() {
            simple.push(webm_simple_tag(meta.word_lyrics_field, words));
        }
    }
    if !simple.is_empty() {
        let mut tag_payload = ebml_elem(ID_TARGETS, &[]);
        for s in simple {
            tag_payload.extend_from_slice(&s);
        }
        let tag_elem = ebml_elem(ID_TAG, &tag_payload);
        out.extend_from_slice(&ebml_elem(ID_TAGS, &tag_elem));
    }

    if let Some(cover) = meta.cover.filter(|c| !c.is_empty()) {
        let file_name = ebml_elem(ID_FILENAME, b"cover.jpg");
        let desc = ebml_elem(ID_FILEDESCRIPTION, b"Cover (front)");
        let mime = ebml_elem(ID_FILEMIMETYPE, meta.cover_mime.as_bytes());
        let uid = ebml_elem(ID_FILEUID, &[0, 0, 0, 0, 0, 0, 0, 1]);
        let data = ebml_elem(ID_FILEDATA, cover);
        let mut attached_payload = Vec::with_capacity(
            file_name.len() + desc.len() + mime.len() + uid.len() + data.len(),
        );
        attached_payload.extend_from_slice(&file_name);
        attached_payload.extend_from_slice(&desc);
        attached_payload.extend_from_slice(&mime);
        attached_payload.extend_from_slice(&uid);
        attached_payload.extend_from_slice(&data);
        let attached = ebml_elem(ID_ATTACHEDFILE, &attached_payload);
        out.extend_from_slice(&ebml_elem(ID_ATTACHMENTS, &attached));
    }
    out
}

fn webm_simple_tag(name: &str, value: &str) -> Vec<u8> {
    let name_elem = ebml_elem(ID_TAGNAME, name.as_bytes());
    let str_elem = ebml_elem(ID_TAGSTRING, value.as_bytes());
    let mut payload = Vec::with_capacity(name_elem.len() + str_elem.len());
    payload.extend_from_slice(&name_elem);
    payload.extend_from_slice(&str_elem);
    ebml_elem(ID_SIMPLETAG, &payload)
}

fn ebml_elem(id: &[u8], payload: &[u8]) -> Vec<u8> {
    let vint = encode_ebml_vint(payload.len() as u64);
    let mut out = Vec::with_capacity(id.len() + vint.len() + payload.len());
    out.extend_from_slice(id);
    out.extend_from_slice(&vint);
    out.extend_from_slice(payload);
    out
}

fn read_ebml_size(bytes: &[u8], offset: usize) -> Option<VintSize> {
    let first = *bytes.get(offset)?;
    let mut width = 1usize;
    let mut mask = 0x80u8;
    while mask != 0 && (first & mask) == 0 {
        mask >>= 1;
        width += 1;
    }
    if mask == 0 || offset.checked_add(width)? > bytes.len() {
        return None;
    }
    let mut value = (first & (mask - 1)) as u64;
    for i in 1..width {
        value = (value << 8) | (bytes[offset + i] as u64);
    }
    let max_val = (1u64 << (7 * width)) - 1;
    Some(VintSize {
        value,
        width,
        is_unknown: value == max_val,
    })
}

fn encode_ebml_vint(value: u64) -> Vec<u8> {
    let mut width = 1usize;
    while width < 8 && value > (1u64 << (7 * width)) - 2 {
        width += 1;
    }
    let mut buf = vec![0u8; width];
    let _ = write_ebml_vint(&mut buf, 0, value, width);
    buf
}

fn write_ebml_vint(bytes: &mut [u8], offset: usize, value: u64, width: usize) -> Option<()> {
    if width == 0 || width > 8 || offset.checked_add(width)? > bytes.len() {
        return None;
    }
    let mut v = value;
    for i in (0..width).rev() {
        bytes[offset + i] = (v & 0xFF) as u8;
        v >>= 8;
    }
    bytes[offset] |= 0x80u8 >> (width - 1);
    Some(())
}

#[inline]
fn read_u32_be(b: &[u8], off: usize) -> Option<u32> {
    let s = b.get(off..off.checked_add(4)?)?;
    Some(u32::from_be_bytes([s[0], s[1], s[2], s[3]]))
}

#[inline]
fn read_u64_be(b: &[u8], off: usize) -> Option<u64> {
    let s = b.get(off..off.checked_add(8)?)?;
    Some(u64::from_be_bytes([s[0], s[1], s[2], s[3], s[4], s[5], s[6], s[7]]))
}

#[inline]
fn write_u32_be(b: &mut [u8], off: usize, value: u32) -> Option<()> {
    let s = b.get_mut(off..off.checked_add(4)?)?;
    s.copy_from_slice(&value.to_be_bytes());
    Some(())
}

#[inline]
fn write_u64_be(b: &mut [u8], off: usize, value: u64) -> Option<()> {
    let s = b.get_mut(off..off.checked_add(8)?)?;
    s.copy_from_slice(&value.to_be_bytes());
    Some(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_meta() -> TagMetadata<'static> {
        TagMetadata {
            title: "Midnight",
            artist: "Vibe",
            album: Some("Echoes"),
            lyrics: Some("[00:01.00]Hello"),
            word_lyrics: Some("[00:01.00]<00:01.00>Hello"),
            word_lyrics_field: "LYRICS_WORD_SYNC",
            cover: Some(&[0xFF, 0xD8, 0xFF, 0xE0]),
            cover_mime: "image/jpeg",
            cover_is_png: false,
        }
    }

    #[test]
    fn flac_rewrites_prefix_and_preserves_audio_offset() {
        let mut file = Vec::new();
        file.extend_from_slice(b"fLaC");
        file.push(0x00); // STREAMINFO, not last
        file.extend_from_slice(&[0, 0, 4]);
        file.extend_from_slice(&[1, 2, 3, 4]);
        file.push(0x81); // PADDING, last
        file.extend_from_slice(&[0, 0, 2]);
        file.extend_from_slice(&[0, 0]);
        let audio_offset = file.len();
        file.extend_from_slice(b"AUDIO_FRAME");

        let rewrite = tag_flac_header(&file, &sample_meta()).expect("valid flac");
        assert_eq!(rewrite.audio_start, audio_offset);
        assert_eq!(&rewrite.metadata[..4], b"fLaC");
        assert_eq!(rewrite.metadata[4], 0x00); // STREAMINFO still first and not last
    }

    #[test]
    fn flac_rejects_bad_magic_or_missing_streaminfo() {
        assert!(tag_flac_header(b"RIFF1234", &sample_meta()).is_none());
        let bad = [b'f', b'L', b'a', b'C', 0x84, 0, 0, 0];
        assert!(tag_flac_header(&bad, &sample_meta()).is_none());
    }

    #[test]
    fn mp4_inserts_udta_and_patches_stco() {
        let mut stco_body = Vec::new();
        stco_body.extend_from_slice(&0u32.to_be_bytes()); // version/flags
        stco_body.extend_from_slice(&1u32.to_be_bytes()); // count=1
        stco_body.extend_from_slice(&0u32.to_be_bytes()); // placeholder offset
        let stco = mp4_box(b"stco", &stco_body);
        let stbl = mp4_box(b"stbl", &stco);
        let minf = mp4_box(b"minf", &stbl);
        let mdia = mp4_box(b"mdia", &minf);
        let trak = mp4_box(b"trak", &mdia);
        let moov_len = 8 + trak.len();
        let mdat_data = b"PCM_BYTES";
        let mdat_offset = (moov_len + 8) as u32;

        let mut file = mp4_box(b"moov", &trak);
        // Patch stco offset to point at mdat_data.
        let stco_entry_off = moov_len - 4;
        write_u32_be(&mut file, stco_entry_off, mdat_offset).unwrap();
        file.extend_from_slice(&mp4_box(b"mdat", mdat_data));

        let tagged = tag_mp4(&file, &sample_meta()).expect("valid mp4");
        let delta = tagged.len() - file.len();
        let patched_entry = read_u32_be(&tagged, stco_entry_off).unwrap();
        assert_eq!(patched_entry, mdat_offset + delta as u32);
    }

    #[test]
    fn webm_appends_and_widens_segment_size_in_place() {
        let mut file = Vec::new();
        file.extend_from_slice(EBML_HEADER_ID);
        file.push(0x82); // width=1, size=2
        file.extend_from_slice(&[0xAA, 0xBB]);
        file.extend_from_slice(SEGMENT_ID);
        let seg_size_off = file.len();
        file.extend_from_slice(&[0x40, 0x04]); // width=2, declared size=4
        file.extend_from_slice(b"DATA");

        let tagged = tag_webm(&file, &sample_meta()).expect("valid webm");
        let delta = tagged.len() - file.len();
        let parsed = read_ebml_size(&tagged, seg_size_off).unwrap();
        assert_eq!(parsed.width, 2);
        assert_eq!(parsed.value, 4 + delta as u64);
    }

    #[test]
    fn webm_rejects_mismatched_declared_size() {
        let mut file = Vec::new();
        file.extend_from_slice(EBML_HEADER_ID);
        file.push(0x80);
        file.extend_from_slice(SEGMENT_ID);
        file.push(0x82);
        file.extend_from_slice(b"DATA"); // 4 != 2
        assert!(tag_webm(&file, &sample_meta()).is_none());
    }
}
