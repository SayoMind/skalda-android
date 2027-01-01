//! Fast pure-Rust ranked prefix search across titles and bodies (Android counterpart of R3 `search.rs`).
//! Uses title-weighted scoring (8:1 ratio matching Windows R3 BM25 weights) and Unicode case folding.

use serde::{Deserialize, Serialize};

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct SearchDocument {
    pub id: String,
    pub title: String,
    pub body: String,
    #[serde(default)]
    pub deleted: bool,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct SearchResult {
    pub id: String,
    pub score: u32,
    pub snippet: String,
}

fn fold_token(s: &str) -> String {
    s.to_lowercase()
        .replace('ё', "е")
        .chars()
        .map(|c| match c {
            'é' | 'è' | 'ê' | 'ë' => 'e',
            'á' | 'à' | 'â' | 'ä' | 'ã' => 'a',
            'ó' | 'ò' | 'ô' | 'ö' | 'õ' => 'o',
            'ú' | 'ù' | 'û' | 'ü' => 'u',
            'í' | 'ì' | 'î' | 'ï' => 'i',
            'ç' => 'c',
            'ñ' => 'n',
            other => other,
        })
        .collect()
}

fn tokenize(s: &str) -> Vec<String> {
    fold_token(s)
        .split(|c: char| !c.is_alphanumeric() && c != '_')
        .filter(|w| !w.is_empty())
        .map(str::to_string)
        .collect()
}

fn build_snippet(body: &str, terms: &[String]) -> String {
    let flat = body.replace(['\n', '\r'], " ");
    let trimmed = flat.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let folded = fold_token(trimmed);
    let byte_hit = terms
        .iter()
        .filter_map(|t| folded.find(t))
        .min()
        .unwrap_or(0);
    let char_hit = folded[..byte_hit.min(folded.len())].chars().count();
    let chars: Vec<char> = trimmed.chars().collect();
    let start = char_hit.saturating_sub(24);
    let end = (start + 96).min(chars.len());
    let mut out = String::new();
    if start > 0 {
        out.push('…');
    }
    out.extend(&chars[start..end]);
    if end < chars.len() {
        out.push('…');
    }
    out
}

pub fn search_documents(docs: &[SearchDocument], query: &str, include_deleted: bool) -> Vec<SearchResult> {
    let terms: Vec<String> = tokenize(query).into_iter().take(32).collect();
    if terms.is_empty() {
        return Vec::new();
    }

    let mut hits = Vec::new();
    for doc in docs {
        if doc.deleted != include_deleted {
            continue;
        }
        let title_tokens = tokenize(&doc.title);
        let body_tokens = tokenize(&doc.body);
        let mut total_score = 0u32;
        let mut all_matched = true;

        for term in &terms {
            let title_exact = title_tokens.iter().any(|w| w == term);
            let title_prefix = title_tokens.iter().any(|w| w.starts_with(term));
            let body_exact = body_tokens.iter().any(|w| w == term);
            let body_prefix = body_tokens.iter().any(|w| w.starts_with(term));

            let term_score = (if title_exact { 16 } else if title_prefix { 8 } else { 0 })
                + (if body_exact { 3 } else if body_prefix { 1 } else { 0 });
            if term_score == 0 {
                all_matched = false;
                break;
            }
            total_score = total_score.saturating_add(term_score);
        }

        if all_matched && total_score > 0 {
            hits.push(SearchResult {
                id: doc.id.clone(),
                score: total_score,
                snippet: build_snippet(&doc.body, &terms),
            });
        }
    }

    hits.sort_by(|a, b| b.score.cmp(&a.score).then_with(|| a.id.cmp(&b.id)));
    hits
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ranks_title_matches_and_folds_diacritics() {
        let docs = vec![
            SearchDocument {
                id: "1".into(),
                title: "Notes".into(),
                body: "A short café note about design".into(),
                deleted: false,
            },
            SearchDocument {
                id: "2".into(),
                title: "Cafe Menu".into(),
                body: "Espresso and paper".into(),
                deleted: false,
            },
            SearchDocument {
                id: "3".into(),
                title: "Cafe Archive".into(),
                body: "Deleted item".into(),
                deleted: true,
            },
        ];
        let res = search_documents(&docs, "café", false);
        assert_eq!(res.len(), 2);
        assert_eq!(res[0].id, "2");
        assert_eq!(res[1].id, "1");
    }
}
