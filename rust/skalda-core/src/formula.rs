//! Numeric subset of Skalda database expressions ported directly from Windows R3 `formula.rs`.
//! Parses a bounded grammar without executing arbitrary code.

use std::collections::{BTreeMap, HashSet};

pub type FieldMap = BTreeMap<String, String>;

struct Parser<'a> {
    rest: &'a str,
    fields: &'a FieldMap,
}

impl Parser<'_> {
    fn eat(&mut self, token: &str) -> bool {
        self.rest = self.rest.trim_start();
        if let Some(after) = self.rest.strip_prefix(token) {
            self.rest = after;
            true
        } else {
            false
        }
    }

    fn expression(&mut self, min: u8, depth: usize) -> Option<f64> {
        if depth > 40 {
            return None;
        }
        let mut v = if self.eat("-") {
            -self.expression(3, depth + 1)?
        } else if self.eat("(") {
            let a = self.expression(0, depth + 1)?;
            self.eat(")").then_some(a)?
        } else if self.eat("prop") {
            if !self.eat("(") || !self.eat("\"") {
                return None;
            }
            let (key, after) = self.rest.split_once('"')?;
            self.rest = after;
            if !self.eat(")") {
                return None;
            }
            let s = self.fields.get(key)?.trim();
            match s {
                "true" => 1.0,
                "false" => 0.0,
                _ => s.replace(',', ".").parse::<f64>().ok()?,
            }
        } else if self.rest.trim_start().starts_with(|c: char| c.is_ascii_alphabetic()) {
            self.rest = self.rest.trim_start();
            let i = self.rest.find('(')?;
            let name = self.rest[..i].trim();
            self.rest = &self.rest[i + 1..];
            let a = self.expression(0, depth + 1)?;
            let b = if self.eat(",") {
                Some(self.expression(0, depth + 1)?)
            } else {
                None
            };
            if !self.eat(")") {
                return None;
            }
            match (name, b) {
                ("round", None) => a.round(),
                ("floor", None) => a.floor(),
                ("ceil", None) => a.ceil(),
                ("abs", None) => a.abs(),
                ("min", Some(b)) => a.min(b),
                ("max", Some(b)) => a.max(b),
                _ => return None,
            }
        } else {
            self.rest = self.rest.trim_start();
            let n = self
                .rest
                .bytes()
                .take_while(|b| b.is_ascii_digit() || *b == b'.')
                .count();
            let f = self.rest[..n].parse().ok()?;
            self.rest = &self.rest[n..];
            f
        };

        loop {
            self.rest = self.rest.trim_start();
            let op = self.rest.as_bytes().first().copied().unwrap_or_default();
            let p = match op {
                b'+' | b'-' => 1,
                b'*' | b'/' | b'%' => 2,
                _ => break,
            };
            if p < min {
                break;
            }
            self.rest = &self.rest[1..];
            let b = self.expression(p + 1, depth + 1)?;
            v = match op {
                b'+' => v + b,
                b'-' => v - b,
                b'*' => v * b,
                b'/' => v / b,
                _ => v % b,
            };
        }
        v.is_finite().then_some(v)
    }
}

pub fn eval(rest: &str, fields: &FieldMap) -> Option<f64> {
    if rest.len() > 4096 {
        return None;
    }
    let mut p = Parser { rest, fields };
    let v = p.expression(0, 0)?;
    p.rest.trim().is_empty().then_some(v)
}

pub fn format_number(v: f64) -> String {
    if v.fract() == 0.0 && v.abs() < 1e15 {
        format!("{}", v as i64)
    } else {
        v.to_string()
    }
}

pub fn eval_display(expr: &str, fields: &FieldMap) -> String {
    match eval(expr, fields) {
        Some(v) => format_number(v),
        None => "#ERROR".to_string(),
    }
}

pub fn update(formulas: &FieldMap, fields: &mut FieldMap) {
    if formulas.is_empty() {
        return;
    }
    for name in formulas.keys() {
        fields.remove(name);
    }
    let mut pending: HashSet<_> = formulas.keys().collect();
    for _ in 0..40 {
        let count = pending.len();
        pending.retain(|name| {
            if let Some(v) = eval(&formulas[*name], fields) {
                fields.insert((*name).clone(), format_number(v));
                false
            } else {
                true
            }
        });
        if pending.is_empty() || pending.len() == count {
            break;
        }
    }
    for name in pending {
        fields.insert(name.clone(), "#ERROR".into());
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn evaluates_chained_formulas_and_detects_cycles() {
        let mut f = FieldMap::from([("Price".into(), "2,5".into())]);
        let rules = FieldMap::from([
            ("A".into(), "round(prop(\"B\") + 1.1)".into()),
            ("B".into(), "prop(\"Price\") * (1+2)".into()),
            ("Cycle".into(), "prop(\"Cycle\")".into()),
        ]);
        update(&rules, &mut f);
        assert_eq!(f["A"], "9");
        assert_eq!(f["B"], "7.5");
        assert_eq!(f["Cycle"], "#ERROR");
        assert_eq!(eval("1/0", &f), None);
        assert_eq!(eval(&"-".repeat(200), &f), None);
    }
}
