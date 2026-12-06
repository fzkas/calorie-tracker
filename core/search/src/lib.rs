//! In-memory food search. All foods' names are kept as folded words (lower case, no accents), so a
//! search is one pass over memory: about a millisecond for ten thousand foods, with no database query.
//!
//! Matching: every query word must match a word of the food's name, a translated/user name (alias) or
//! brand: exactly, as a prefix ("kenye" → "kenyér"), inside a compound word ("kenyér" → "rozskenyér")
//! or, for words of 4+ letters, with one typo ("brad" → "bread").
//!
//! Ranking, highest first: better word matches, the first word matching the start of a name, names
//! that are mostly made of the query (short names), favorites, often-logged foods, the user's own foods,
//! foods with translated names (the common ones).

use std::collections::HashMap;

use ct_domain::text::fold;

/// One food as the index sees it.
#[derive(Debug, Clone, PartialEq)]
pub struct Doc {
    pub id: i64,
    pub name: String,
    pub brand: Option<String>,
    pub aliases: Vec<String>,
    pub favorite: bool,
    pub user_food: bool,
    pub uses: u32,
}

#[derive(Debug)]
struct Entry {
    id: i64,
    /// Name first, then aliases. Each is a list of folded words.
    names: Vec<Vec<Box<str>>>,
    brand: Vec<Box<str>>,
    name_len: usize,
    favorite: bool,
    user_food: bool,
    uses: u32,
}

#[derive(Debug, Default)]
pub struct Index {
    entries: Vec<Entry>,
    pos: HashMap<i64, usize>,
}

/// Splits folded text into words; punctuation (", / % ( )") separates words.
fn words(s: &str) -> Vec<Box<str>> {
    fold(s)
        .split(|c: char| !c.is_alphanumeric())
        .filter(|w| !w.is_empty())
        .map(Box::from)
        .collect()
}

impl Index {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn from_docs(docs: impl IntoIterator<Item = Doc>) -> Self {
        let mut index = Self::new();
        for d in docs {
            index.upsert(d);
        }
        index
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    /// Adds a food, or replaces it if the id is already indexed.
    pub fn upsert(&mut self, d: Doc) {
        let mut names = vec![words(&d.name)];
        names.extend(d.aliases.iter().map(|a| words(a)).filter(|w| !w.is_empty()));
        let entry = Entry {
            id: d.id,
            names,
            brand: d.brand.as_deref().map(words).unwrap_or_default(),
            name_len: d.name.chars().count(),
            favorite: d.favorite,
            user_food: d.user_food,
            uses: d.uses,
        };
        match self.pos.get(&d.id) {
            Some(&i) => self.entries[i] = entry,
            None => {
                self.pos.insert(d.id, self.entries.len());
                self.entries.push(entry);
            }
        }
    }

    pub fn remove(&mut self, id: i64) {
        if let Some(i) = self.pos.remove(&id) {
            self.entries.swap_remove(i);
            if let Some(moved) = self.entries.get(i) {
                self.pos.insert(moved.id, i);
            }
        }
    }

    pub fn set_favorite(&mut self, id: i64, favorite: bool) {
        if let Some(&i) = self.pos.get(&id) {
            self.entries[i].favorite = favorite;
        }
    }

    /// Changes a food's use count by `delta` (logging adds 1, deleting an entry removes 1).
    pub fn add_uses(&mut self, id: i64, delta: i64) {
        if let Some(&i) = self.pos.get(&id) {
            let e = &mut self.entries[i];
            e.uses = (i64::from(e.uses) + delta).clamp(0, i64::from(u32::MAX)) as u32;
        }
    }

    /// Ids of the best matches, best first. An empty query finds nothing.
    pub fn search(&self, query: &str, limit: usize) -> Vec<i64> {
        let q = words(query);
        if q.is_empty() || limit == 0 {
            return Vec::new();
        }
        let mut hits: Vec<(f64, usize, i64)> = self
            .entries
            .iter()
            .filter_map(|e| score(e, &q).map(|s| (s, e.name_len, e.id)))
            .collect();
        hits.sort_by(|a, b| b.0.total_cmp(&a.0).then(a.1.cmp(&b.1)).then(a.2.cmp(&b.2)));
        hits.truncate(limit);
        hits.into_iter().map(|(_, _, id)| id).collect()
    }
}

const EXACT: f64 = 4.0;
const PREFIX: f64 = 2.0;
const INSIDE: f64 = 1.0;
const TYPO: f64 = 0.8;

/// How well query word `w` matches word `t` (0 = not at all).
fn word_score(w: &str, t: &str) -> f64 {
    if t == w
        || t.strip_suffix('s')
            .is_some_and(|stem| stem == w || stem.strip_suffix('e') == Some(w))
    {
        EXACT // "apple" = "apples", "tomato" = "tomatoes"
    } else if t.starts_with(w) {
        PREFIX
    } else if w.len() >= 3 && t.contains(w) {
        INSIDE
    } else if w.len() >= 4 && one_typo(w, t) || w.len() >= 5 && prefix_one_typo(w, t) {
        TYPO
    } else {
        0.0
    }
}

/// The best match of `w` in a list of words, and whether it was the first word.
fn best(w: &str, ws: &[Box<str>]) -> (f64, bool) {
    let mut top = (0.0, false);
    for (i, t) in ws.iter().enumerate() {
        let s = word_score(w, t);
        if s > top.0 {
            top = (s, i == 0);
        }
    }
    top
}

fn score(e: &Entry, q: &[Box<str>]) -> Option<f64> {
    // Score each name (the name and each alias) on its own and keep the best; brand words help any name.
    let mut best_total: Option<f64> = None;
    for name in &e.names {
        let mut total = 0.0;
        let mut first_hit = false;
        for (k, w) in q.iter().enumerate() {
            let (n, first) = best(w, name);
            let (b, _) = best(w, &e.brand);
            let s = n.max(b * 0.8);
            if s == 0.0 {
                total = -1.0;
                break;
            }
            if k == 0 && first && n >= PREFIX {
                first_hit = true;
            }
            total += s;
        }
        if total < 0.0 {
            continue;
        }
        if first_hit {
            total += 1.5;
        }
        // Short names made mostly of the query rank higher ("Egg, whole, raw" before
        // "Egg substitute, powder, ...").
        total += (q.len() as f64 / name.len().max(1) as f64).min(1.0);
        best_total = Some(best_total.map_or(total, |b: f64| b.max(total)));
    }
    let mut s = best_total?;
    if e.favorite {
        s += 3.0;
    }
    s += (1.5 * (1.0 + f64::from(e.uses)).ln()).min(6.0);
    if e.user_food {
        s += 1.0;
    }
    // Foods with a translated or user-given name are the common ones ("Milk, whole" rather than
    // "Milk, sheep"): the alias table was written for everyday foods.
    if e.names.len() > 1 {
        s += 1.5 + 0.1 * (e.names.len() - 1).min(3) as f64; // more names, more common
    }
    Some(s)
}

/// True if `a` and `b` differ by exactly one edit (insert, delete, replace or swap of neighbours).
fn one_typo(a: &str, b: &str) -> bool {
    if a.len().abs_diff(b.len()) > 2 {
        return false; // even with 2-byte letters, more than one edit apart
    }
    if a.is_ascii() && b.is_ascii() {
        return one_typo_slices(a.as_bytes(), b.as_bytes());
    }
    let a: Vec<char> = a.chars().collect();
    let b: Vec<char> = b.chars().collect();
    one_typo_slices(&a, &b)
}

/// True if the start of `t` is one edit away from `w` (a typo in a word still being typed).
fn prefix_one_typo(w: &str, t: &str) -> bool {
    if w.is_ascii() && t.is_ascii() {
        return prefix_one_typo_slices(w.as_bytes(), t.as_bytes());
    }
    let w: Vec<char> = w.chars().collect();
    let t: Vec<char> = t.chars().collect();
    prefix_one_typo_slices(&w, &t)
}

fn prefix_one_typo_slices<T: PartialEq>(w: &[T], t: &[T]) -> bool {
    if t.len() <= w.len() {
        return false; // whole-word typos are handled by `one_typo`
    }
    (w.len().saturating_sub(1)..=(w.len() + 1).min(t.len())).any(|n| one_typo_slices(w, &t[..n]))
}

fn one_typo_slices<T: PartialEq>(a: &[T], b: &[T]) -> bool {
    let (la, lb) = (a.len(), b.len());
    if la.abs_diff(lb) > 1 || a == b {
        return false;
    }
    let start = a.iter().zip(b).take_while(|(x, y)| x == y).count();
    let (a, b) = (&a[start..], &b[start..]);
    match la.cmp(&lb) {
        std::cmp::Ordering::Equal => {
            a[1..] == b[1..] || (a.len() >= 2 && a[0] == b[1] && a[1] == b[0] && a[2..] == b[2..])
        }
        std::cmp::Ordering::Less => a == &b[1..],
        std::cmp::Ordering::Greater => &a[1..] == b,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::Instant;

    fn doc(id: i64, name: &str) -> Doc {
        Doc {
            id,
            name: name.into(),
            brand: None,
            aliases: Vec::new(),
            favorite: false,
            user_food: false,
            uses: 0,
        }
    }

    fn sample() -> Index {
        Index::from_docs([
            Doc {
                aliases: vec!["rozskenyér".into()],
                ..doc(1, "Bread, rye")
            },
            doc(2, "Bread, wheat, toasted"),
            doc(3, "Egg, whole, raw, fresh"),
            doc(4, "Egg substitute, liquid, fat free, with added vitamins"),
            Doc {
                aliases: vec!["túró".into()],
                ..doc(5, "Cheese, cottage, lowfat, 1% milkfat")
            },
            Doc {
                brand: Some("Pöttyös".into()),
                user_food: true,
                ..doc(6, "Túró Rudi")
            },
            doc(7, "Rice, white, long-grain, cooked"),
        ])
    }

    #[test]
    fn words_in_any_order_and_prefixes() {
        let i = sample();
        assert_eq!(i.search("rye bread", 10), vec![1]);
        assert_eq!(i.search("bre", 10)[..2], [1, 2]);
        assert_eq!(i.search("whole egg", 10), vec![3]);
        assert!(i.search("", 10).is_empty());
        assert!(i.search("pizza", 10).is_empty());
    }

    #[test]
    fn aliases_accents_and_compound_words() {
        let i = sample();
        assert_eq!(i.search("rozskenyer", 10), vec![1]);
        assert_eq!(i.search("kenyér", 10), vec![1]); // inside "rozskenyér"
        let turo = i.search("turo", 10);
        assert_eq!(turo.len(), 2);
        assert!(turo.contains(&5) && turo.contains(&6));
        assert_eq!(i.search("pottyos", 10), vec![6]); // brand
    }

    #[test]
    fn one_typo_is_forgiven_for_longer_words() {
        let i = sample();
        assert_eq!(i.search("brad", 10)[..2], [1, 2]); // missing letter
        assert_eq!(i.search("rcie", 10), vec![7]); // swapped letters
        assert_eq!(i.search("whoel", 10), vec![3]);
        assert!(i.search("rye braed toasted", 10).is_empty()); // every word must match
        assert!(one_typo("bread", "brad") && one_typo("bread", "braed") && !one_typo("bread", "bread"));
        assert!(!one_typo("bread", "brd"));
        assert!(prefix_one_typo("cotage", "cottage"));
    }

    #[test]
    fn ranking_prefers_short_names_favorites_and_use() {
        let mut i = sample();
        assert_eq!(i.search("egg", 10), vec![3, 4]); // both start with "egg"; the shorter name wins
        i.set_favorite(4, true);
        assert_eq!(i.search("egg", 10), vec![4, 3]);
        i.set_favorite(4, false);
        i.add_uses(4, 20);
        assert_eq!(i.search("egg", 10)[0], 4);
        i.add_uses(4, -20);
        assert_eq!(i.search("egg", 10)[0], 3);
    }

    #[test]
    fn upsert_and_remove_keep_positions_right() {
        let mut i = sample();
        i.remove(1);
        assert_eq!(i.len(), 6);
        assert!(i.search("rozskenyer", 10).is_empty());
        i.upsert(doc(7, "Rice, brown, cooked")); // replaces
        assert_eq!(i.len(), 6);
        assert_eq!(i.search("brown", 10), vec![7]);
        assert!(i.search("white", 10).is_empty());
        i.remove(3);
        i.remove(42); // unknown: ignored
        assert_eq!(i.search("vitamins", 10), vec![4]);
        assert_eq!(i.search("cooked", 10), vec![7]);
    }

    /// The spec asks for search under 50 ms. 20 000 foods (2.5× the USDA set) must take far less.
    #[test]
    fn search_is_fast() {
        let words = [
            "chicken", "breast", "raw", "cooked", "bread", "rye", "milk", "whole", "cheese", "beef",
        ];
        let docs = (0..20_000).map(|n| Doc {
            aliases: vec![format!("étel{n}")],
            ..doc(
                n,
                &format!(
                    "{}, {}, {}, item {n}",
                    words[n as usize % 10],
                    words[(n as usize / 10) % 10],
                    words[(n as usize / 100) % 10]
                ),
            )
        });
        let i = Index::from_docs(docs);
        let start = Instant::now();
        for q in ["chick", "rye bread", "chiken brest", "milk whole raw", "x"] {
            i.search(q, 50);
        }
        let per_query = start.elapsed() / 5;
        // Debug builds are ~10× slower than the release build in the app.
        let budget = if cfg!(debug_assertions) { 250 } else { 25 };
        assert!(per_query.as_millis() < budget, "search took {per_query:?}");
    }
}
