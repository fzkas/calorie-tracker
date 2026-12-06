//! Text normalisation for search: lower case, accents removed, so "Túró" matches "turo".

/// Folds a string for matching: lower case, Latin accents stripped, whitespace collapsed.
pub fn fold(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut last_space = true;
    for c in s.chars().flat_map(char::to_lowercase) {
        if c.is_whitespace() {
            if !last_space {
                out.push(' ');
            }
            last_space = true;
            continue;
        }
        last_space = false;
        match strip_accent(c) {
            Some(base) => out.push_str(base),
            None => out.push(c),
        }
    }
    if out.ends_with(' ') {
        out.pop();
    }
    out
}

/// True if every word of `query` occurs somewhere in `text` (both folded).
pub fn matches_all_words(text_folded: &str, query_folded: &str) -> bool {
    query_folded
        .split(' ')
        .filter(|w| !w.is_empty())
        .all(|w| text_folded.contains(w))
}

/// Base letters for the accented Latin letters used in Hungarian and other EU languages.
fn strip_accent(c: char) -> Option<&'static str> {
    Some(match c {
        'á' | 'à' | 'â' | 'ä' | 'ã' | 'å' | 'ą' | 'ă' => "a",
        'é' | 'è' | 'ê' | 'ë' | 'ę' | 'ě' => "e",
        'í' | 'ì' | 'î' | 'ï' => "i",
        'ó' | 'ò' | 'ô' | 'ö' | 'õ' | 'ő' | 'ø' => "o",
        'ú' | 'ù' | 'û' | 'ü' | 'ű' | 'ů' => "u",
        'ý' | 'ÿ' => "y",
        'ç' | 'č' | 'ć' => "c",
        'ñ' | 'ň' | 'ń' => "n",
        'š' | 'ś' | 'ş' | 'ș' => "s",
        'ž' | 'ź' | 'ż' => "z",
        'ř' => "r",
        'ď' => "d",
        'ť' | 'ț' => "t",
        'ł' | 'ľ' | 'ĺ' => "l",
        'ß' => "ss",
        _ => return None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hungarian_accents_fold() {
        assert_eq!(fold("Túró Rudi"), "turo rudi");
        assert_eq!(fold("ŐSZIBARACK  Ünnepi"), "oszibarack unnepi");
        assert_eq!(fold("árvíztűrő tükörfúrógép"), "arvizturo tukorfurogep");
    }

    #[test]
    fn whitespace_is_collapsed() {
        assert_eq!(fold("  rye   bread \t"), "rye bread");
    }

    #[test]
    fn word_matching() {
        let t = fold("Rozskenyér, szeletelt (Pékség)");
        assert!(matches_all_words(&t, &fold("kenyer rozs")));
        assert!(matches_all_words(&t, &fold("PÉKSÉG")));
        assert!(!matches_all_words(&t, &fold("kenyer tej")));
        assert!(matches_all_words(&t, ""));
    }
}
