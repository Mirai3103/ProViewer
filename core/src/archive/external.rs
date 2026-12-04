//! A book whose bytes live outside the process's file system view (Android SAF documents),
//! read through a caller-supplied entry reader.

use super::folder::MAX_DEPTH;
use super::{
    check_entry_size, is_page_name, page_at, read_bounded, read_prefix_bounded, PageEntry,
    PageSource,
};
use crate::error::{EngineError, Result};
use crate::limits::Limits;
use crate::natsort::natural_path_cmp;

/// One file of an external folder, as listed by the caller.
#[derive(uniffi::Record, Clone, Debug, PartialEq, Eq)]
pub struct ExternalEntry {
    /// `/`-separated path relative to the folder.
    pub name: String,
    /// Size announced by the provider. Untrusted, always re-checked while reading.
    pub size: u64,
}

/// Opens the bytes of listed entries on demand.
pub trait EntryReader: Send + Sync {
    /// A fresh reader positioned at the start of entry `index` (an index into the list given to
    /// [`ExternalSource::new`]).
    fn open_entry(&self, index: usize) -> Result<Box<dyn std::io::Read + Send>>;
}

/// Page source over a caller-listed set of entries.
pub struct ExternalSource {
    entries: Vec<PageEntry>,
    reader: Box<dyn EntryReader>,
    limits: Limits,
}

impl ExternalSource {
    /// Applies the same entry-count, total-size, page-name and depth rules as `FolderSource`.
    /// `source_index` of a page is its index in `list`.
    pub fn new(
        list: Vec<ExternalEntry>,
        reader: Box<dyn EntryReader>,
        limits: Limits,
    ) -> Result<ExternalSource> {
        let mut seen: u64 = 0;
        let mut total: u64 = 0;
        let mut entries = Vec::new();
        for (index, item) in list.into_iter().enumerate() {
            seen += 1;
            if seen > u64::from(limits.max_entries) {
                return Err(EngineError::LimitExceeded {
                    limit: "entries".into(),
                    value: seen,
                    max: u64::from(limits.max_entries),
                });
            }
            total = total.saturating_add(item.size);
            if total > limits.max_total_bytes {
                return Err(EngineError::LimitExceeded {
                    limit: "total_bytes".into(),
                    value: total,
                    max: limits.max_total_bytes,
                });
            }
            let depth = item.name.matches('/').count();
            if item.size > 0
                && !item.name.is_empty()
                && depth <= MAX_DEPTH
                && is_page_name(&item.name)
            {
                entries.push(PageEntry {
                    name: item.name,
                    source_index: index,
                    declared_size: item.size,
                });
            }
        }
        if entries.is_empty() {
            return Err(EngineError::NoPages);
        }
        entries.sort_by(|a, b| natural_path_cmp(&a.name, &b.name));
        Ok(ExternalSource {
            entries,
            reader,
            limits,
        })
    }
}

impl PageSource for ExternalSource {
    fn pages(&self) -> &[PageEntry] {
        &self.entries
    }

    fn read(&self, page: usize) -> Result<Vec<u8>> {
        let e = page_at(&self.entries, page)?;
        check_entry_size(e.declared_size, &self.limits)?;
        let reader = self.reader.open_entry(e.source_index)?;
        read_bounded(reader, e.declared_size, self.limits.max_entry_bytes)
    }

    fn read_prefix(&self, page: usize, max_len: usize) -> Result<Vec<u8>> {
        let e = page_at(&self.entries, page)?;
        let reader = self.reader.open_entry(e.source_index)?;
        read_prefix_bounded(reader, e.declared_size, max_len)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::error::EngineError;
    use std::io::Cursor;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::Arc;

    /// `Some(bytes)` opens a cursor, `None` fails like a deleted document.
    struct MemReader(Vec<Option<Vec<u8>>>);

    impl EntryReader for MemReader {
        fn open_entry(&self, index: usize) -> Result<Box<dyn std::io::Read + Send>> {
            match &self.0[index] {
                Some(bytes) => Ok(Box::new(Cursor::new(bytes.clone()))),
                None => Err(EngineError::Io {
                    message: "gone".into(),
                }),
            }
        }
    }

    /// Counts `open_entry` calls, then serves `bytes` for every entry.
    struct CountingReader {
        calls: Arc<AtomicUsize>,
        bytes: Vec<u8>,
    }

    impl EntryReader for CountingReader {
        fn open_entry(&self, _index: usize) -> Result<Box<dyn std::io::Read + Send>> {
            self.calls.fetch_add(1, Ordering::SeqCst);
            Ok(Box::new(Cursor::new(self.bytes.clone())))
        }
    }

    fn entry(name: &str, size: u64) -> ExternalEntry {
        ExternalEntry {
            name: name.into(),
            size,
        }
    }

    fn no_bytes(n: usize) -> Box<dyn EntryReader> {
        Box::new(MemReader(vec![None; n]))
    }

    #[test]
    fn orders_filters_and_keeps_source_index() {
        let list = vec![
            entry("10.jpg", 1),
            entry("2.jpg", 1),
            entry("notes.txt", 1),
            entry(".h.jpg", 1),
            entry("sub/1.png", 1),
            entry("__MACOSX/a.jpg", 1),
            entry("a/b/c/d/ok.jpg", 1),
            entry("a/b/c/d/e/no.jpg", 1),
            entry("z.jpg", 0),
        ];
        let n = list.len();
        let src = ExternalSource::new(list, no_bytes(n), Limits::default()).unwrap();
        let names: Vec<&str> = src.pages().iter().map(|p| p.name.as_str()).collect();
        assert_eq!(names, ["2.jpg", "10.jpg", "a/b/c/d/ok.jpg", "sub/1.png"]);
        let idx: Vec<usize> = src.pages().iter().map(|p| p.source_index).collect();
        assert_eq!(idx, [1, 0, 6, 4]);
    }

    #[test]
    fn limits_count_every_entry_and_total() {
        let four = || {
            (1..=4)
                .map(|i| entry(&format!("{i}.jpg"), 10))
                .collect::<Vec<_>>()
        };
        let few = Limits {
            max_entries: 3,
            ..Limits::default()
        };
        assert!(matches!(
            ExternalSource::new(four(), no_bytes(4), few),
            Err(EngineError::LimitExceeded { ref limit, max: 3, .. }) if limit == "entries"
        ));
        let small = Limits {
            max_total_bytes: 30,
            ..Limits::default()
        };
        assert!(matches!(
            ExternalSource::new(four(), no_bytes(4), small),
            Err(EngineError::LimitExceeded { ref limit, .. }) if limit == "total_bytes"
        ));
        assert!(matches!(
            ExternalSource::new(vec![], no_bytes(0), Limits::default()),
            Err(EngineError::NoPages)
        ));
        assert!(matches!(
            ExternalSource::new(vec![entry("notes.txt", 5)], no_bytes(1), Limits::default()),
            Err(EngineError::NoPages)
        ));
    }

    #[test]
    fn read_checks_declared_size() {
        let source = |declared: u64, bytes: Vec<u8>, limits: Limits| {
            let calls = Arc::new(AtomicUsize::new(0));
            let reader = CountingReader {
                calls: calls.clone(),
                bytes,
            };
            let src = ExternalSource::new(vec![entry("1.jpg", declared)], Box::new(reader), limits)
                .unwrap();
            (src, calls)
        };
        let (src, _) = source(5, vec![9; 5], Limits::default());
        assert_eq!(src.read(0).unwrap(), vec![9u8; 5]);
        let (src, _) = source(5, vec![9; 6], Limits::default());
        assert!(matches!(src.read(0), Err(EngineError::Corrupt { .. })));
        let (src, _) = source(5, vec![9; 4], Limits::default());
        assert!(matches!(src.read(0), Err(EngineError::Corrupt { .. })));
        let small = Limits {
            max_entry_bytes: 4,
            ..Limits::default()
        };
        let (src, calls) = source(5, vec![9; 5], small);
        assert!(matches!(
            src.read(0),
            Err(EngineError::LimitExceeded { ref limit, .. }) if limit == "entry_bytes"
        ));
        assert_eq!(
            calls.load(Ordering::SeqCst),
            0,
            "no open for an oversize entry"
        );
        let (src, _) = source(5, vec![9; 5], Limits::default());
        assert_eq!(src.read_prefix(0, 3).unwrap(), vec![9u8; 3]);
    }

    #[test]
    fn reader_error_is_per_page_and_book_stays_open() {
        let list = vec![entry("1.jpg", 2), entry("2.jpg", 2), entry("3.jpg", 2)];
        let reader = MemReader(vec![Some(vec![1; 2]), None, Some(vec![3; 2])]);
        let src = ExternalSource::new(list, Box::new(reader), Limits::default()).unwrap();
        assert!(matches!(src.read(1), Err(EngineError::Io { .. })));
        assert_eq!(src.read(0).unwrap(), vec![1u8; 2]);
        assert_eq!(src.read(2).unwrap(), vec![3u8; 2]);
    }
}
