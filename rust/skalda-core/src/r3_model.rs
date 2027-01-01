//! Compatible Windows Rust R3 `workspace.json` schema parser & validator.
//! Allows Android to inspect, validate, and summarize R3 desktop books directly in native Rust.

use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

#[derive(Clone, Default, Debug, Serialize, Deserialize)]
pub struct R3Task {
    #[serde(default)]
    pub key: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub stage: usize,
    #[serde(default)]
    pub undated: bool,
    #[serde(default)]
    pub date: String,
    #[serde(default)]
    pub fields: BTreeMap<String, String>,
}

#[derive(Clone, Default, Debug, Serialize, Deserialize)]
pub struct R3Tracker {
    #[serde(default)]
    pub key: String,
    #[serde(default)]
    pub tasks: Vec<R3Task>,
    #[serde(default)]
    pub fields: Vec<String>,
    #[serde(default)]
    pub formulas: BTreeMap<String, String>,
    #[serde(default)]
    pub view: usize,
}

#[derive(Clone, Default, Debug, Serialize, Deserialize)]
pub struct R3Page {
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub text: String,
    #[serde(default)]
    pub favorite: bool,
    #[serde(default)]
    pub deleted: bool,
    #[serde(default)]
    pub cover: usize,
    #[serde(default)]
    pub background: usize,
    #[serde(default)]
    pub emoji: Option<String>,
    #[serde(default)]
    pub parent: Option<usize>,
    #[serde(default)]
    pub position: Option<usize>,
    #[serde(default)]
    pub visited: u64,
    #[serde(default)]
    pub tracker: Option<R3Tracker>,
}

#[derive(Clone, Default, Debug, Serialize, Deserialize)]
pub struct R3Book {
    #[serde(default)]
    pub pages: Vec<R3Page>,
    #[serde(default)]
    pub active: usize,
    #[serde(default)]
    pub tabs: Vec<usize>,
    #[serde(default)]
    pub matte: bool,
    #[serde(default)]
    pub mica: bool,
    #[serde(default)]
    pub smooth_paper: bool,
    #[serde(default)]
    pub dark: bool,
    #[serde(default)]
    pub system_theme: bool,
    #[serde(default)]
    pub language: usize,
    #[serde(default)]
    pub wide: bool,
    #[serde(default)]
    pub accent: usize,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct R3Summary {
    pub valid: bool,
    pub total_pages: usize,
    pub active_pages: usize,
    pub deleted_pages: usize,
    pub trackers: usize,
    pub accent: usize,
    pub dark: bool,
    pub error: Option<String>,
}

pub fn summarize_workspace_json(json: &str) -> R3Summary {
    if json.len() > 64 * 1024 * 1024 {
        return R3Summary {
            valid: false,
            total_pages: 0,
            active_pages: 0,
            deleted_pages: 0,
            trackers: 0,
            accent: 0,
            dark: false,
            error: Some("workspace.json exceeds 64 MiB safety limit".into()),
        };
    }

    match serde_json::from_str::<R3Book>(json) {
        Ok(book) => {
            let deleted = book.pages.iter().filter(|p| p.deleted).count();
            let trackers = book.pages.iter().filter(|p| p.tracker.is_some()).count();
            R3Summary {
                valid: true,
                total_pages: book.pages.len(),
                active_pages: book.pages.len().saturating_sub(deleted),
                deleted_pages: deleted,
                trackers,
                accent: book.accent,
                dark: book.dark,
                error: None,
            }
        }
        Err(err) => R3Summary {
            valid: false,
            total_pages: 0,
            active_pages: 0,
            deleted_pages: 0,
            trackers: 0,
            accent: 0,
            dark: false,
            error: Some(err.to_string()),
        },
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_r3_book_summary() {
        let sample = r#"{
            "pages": [
                {"title": "Start", "text": "Hello", "favorite": true, "deleted": false, "cover": 1},
                {"title": "Tasks", "text": "", "deleted": false, "tracker": {"tasks": [{"name": "A", "stage": 0}]}},
                {"title": "Old", "deleted": true}
            ],
            "active": 0,
            "tabs": [0, 1],
            "dark": true,
            "accent": 5
        }"#;
        let s = summarize_workspace_json(sample);
        assert!(s.valid);
        assert_eq!(s.total_pages, 3);
        assert_eq!(s.active_pages, 2);
        assert_eq!(s.deleted_pages, 1);
        assert_eq!(s.trackers, 1);
        assert_eq!(s.accent, 5);
        assert!(s.dark);
    }
}
