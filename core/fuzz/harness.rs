//! Fuzz entry logic shared by the libFuzzer targets and by `core/tests/fuzz_regressions.rs`
//! (included with `#[path]`), so a crash input replayed on the host runs exactly the code the fuzzer ran.
//!
//! Results are ignored on purpose: only crashes, OOM and timeouts count as findings.
#![allow(dead_code)] // each target uses one of the entry points

use proviewer_core::archive::{EntryReader, ExternalEntry, ExternalSource, PageSource, ZipSource};
use proviewer_core::decode::{decode, probe, sniff, supported_denoms};
use proviewer_core::error::{EngineError, Result};
use proviewer_core::limits::Limits;
use std::io::Cursor;

/// Fuzz limits: small enough that one input stays well inside `-malloc_limit_mb=512`.
pub const LIMITS: Limits = Limits {
    max_entries: 256,
    max_entry_bytes: 8 * 1024 * 1024,
    max_total_bytes: 64 * 1024 * 1024,
    max_image_pixels: 4_000_000,
    max_image_dimension: 16_384,
};

/// At most this many pages of one archive are exercised per input.
const MAX_PAGES: usize = 32;

pub fn run_archive(data: &[u8]) {
    let Ok(src) = ZipSource::from_reader(Cursor::new(data.to_vec()), LIMITS) else {
        return;
    };
    for i in 0..src.pages().len().min(MAX_PAGES) {
        let _ = src.read_prefix(i, 4096);
        if let Ok(bytes) = src.read(i) {
            let _ = probe(&bytes);
            let _ = decode(&bytes, 1, &LIMITS);
        }
    }
}

pub fn run_decode(data: &[u8]) {
    let _ = probe(data);
    let Ok(format) = sniff(data) else {
        return;
    };
    for &denom in supported_denoms(format) {
        let _ = decode(data, denom, &LIMITS);
    }
}

/// At most this many records of one `external` input are listed.
const MAX_RECORDS: usize = 256;

/// Serves the content of each parsed record. An empty record fails to open, like a deleted document.
struct RecordReader(Vec<Vec<u8>>);

impl EntryReader for RecordReader {
    fn open_entry(&self, index: usize) -> Result<Box<dyn std::io::Read + Send>> {
        match self.0.get(index) {
            Some(content) if !content.is_empty() => Ok(Box::new(Cursor::new(content.clone()))),
            _ => Err(EngineError::Io {
                message: "entry unavailable".to_string(),
            }),
        }
    }
}

/// Decodes the `external` input format: records of `[tag: u8][name: tag & 0x7F bytes][len: u32 LE][content: len
/// bytes]`. Parsing stops at a truncated record or after 256 records. The declared size is `len + 1` when
/// `tag & 0x80` is set (a provider that lies about the size) and `len` otherwise.
fn parse_external(data: &[u8]) -> (Vec<ExternalEntry>, Vec<Vec<u8>>) {
    let mut entries = Vec::new();
    let mut contents = Vec::new();
    let mut rest = data;
    while entries.len() < MAX_RECORDS {
        let Some((&tag, tail)) = rest.split_first() else {
            break;
        };
        let name_len = usize::from(tag & 0x7F);
        if tail.len() < name_len + 4 {
            break;
        }
        let (name, tail) = tail.split_at(name_len);
        let (len_bytes, tail) = tail.split_at(4);
        let len = u32::from_le_bytes([len_bytes[0], len_bytes[1], len_bytes[2], len_bytes[3]]);
        let Some(content) = usize::try_from(len).ok().and_then(|n| tail.get(..n)) else {
            break;
        };
        entries.push(ExternalEntry {
            name: String::from_utf8_lossy(name).into_owned(),
            size: u64::from(len) + u64::from(tag & 0x80 != 0),
        });
        contents.push(content.to_vec());
        rest = &tail[content.len()..];
    }
    (entries, contents)
}

/// The page source an `external` input describes.
pub fn external_source(data: &[u8]) -> Result<ExternalSource> {
    let (entries, contents) = parse_external(data);
    ExternalSource::new(entries, Box::new(RecordReader(contents)), LIMITS)
}

pub fn run_external(data: &[u8]) {
    let Ok(src) = external_source(data) else {
        return;
    };
    for i in 0..src.pages().len().min(MAX_PAGES) {
        let _ = src.read_prefix(i, 4096);
        if let Ok(bytes) = src.read(i) {
            let _ = probe(&bytes);
            let _ = decode(&bytes, 1, &LIMITS);
        }
    }
}
