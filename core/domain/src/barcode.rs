//! Retail barcodes (EAN-13, EAN-8, UPC-A, UPC-E as printed on food packages).

/// Cleans up a scanned or typed barcode: keeps digits only, accepts lengths 8, 12 and 13 with a correct
/// check digit. UPC-A (12 digits) becomes EAN-13 with a leading 0, the form Open Food Facts uses.
/// Returns `None` for anything else, so a misread scan is never looked up.
pub fn normalize(input: &str) -> Option<String> {
    let digits: String = input
        .chars()
        .filter(|c| !c.is_whitespace() && *c != '-')
        .collect();
    if digits.is_empty() || !digits.chars().all(|c| c.is_ascii_digit()) {
        return None;
    }
    let code = match digits.len() {
        8 | 13 => digits,
        12 => format!("0{digits}"),
        _ => return None,
    };
    check_digit_ok(&code).then_some(code)
}

/// GS1 check digit: weights 3,1,3,1... from the right, excluding the check digit itself.
fn check_digit_ok(code: &str) -> bool {
    let d: Vec<u32> = code.bytes().map(|b| u32::from(b - b'0')).collect();
    let (body, check) = d.split_at(d.len() - 1);
    let sum: u32 = body
        .iter()
        .rev()
        .enumerate()
        .map(|(i, v)| if i % 2 == 0 { v * 3 } else { *v })
        .sum();
    (10 - sum % 10) % 10 == check[0]
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn valid_codes() {
        assert_eq!(normalize("5998200750151").as_deref(), Some("5998200750151")); // Túró Rudi
        assert_eq!(normalize(" 5998200 750151 ").as_deref(), Some("5998200750151"));
        assert_eq!(normalize("96385074").as_deref(), Some("96385074")); // EAN-8
        assert_eq!(normalize("036000291452").as_deref(), Some("0036000291452")); // UPC-A
    }

    #[test]
    fn invalid_codes() {
        assert_eq!(normalize("5998200750152"), None); // wrong check digit
        assert_eq!(normalize("12345"), None);
        assert_eq!(normalize("abc"), None);
        assert_eq!(normalize(""), None);
        assert_eq!(normalize("59982007501x1"), None);
    }
}
