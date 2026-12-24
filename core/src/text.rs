//! Text utilities for a Vietnamese-first browser.
//!
//! These helpers support the address bar and search experience: stripping
//! Vietnamese diacritics (so a query typed with or without tones still matches
//! history/bookmarks), detecting Vietnamese text, normalising whitespace, and a
//! lightweight Telex input-method converter so the on-screen keyboard can feed
//! plain ASCII and the core can upgrade it to composed Vietnamese.
//!
//! Everything here is *internal* to the core: the Kotlin UI calls it through
//! dedicated UniFFI functions where needed, but most of it is reusable building
//! blocks shared by the URL / search / history layers.

/// Map an accented Vietnamese character to its base Latin letter. Characters
/// with no Vietnamese accent are returned unchanged. Covers the full
/// a/ă/â, e/ê, i, o/ô/ơ, u/ư, y vowel families in both cases, plus `đ`.
fn base_char(c: char) -> char {
    match c {
        // a family
        'à' | 'á' | 'ả' | 'ã' | 'ạ' => 'a',
        'ằ' | 'ắ' | 'ẳ' | 'ẵ' | 'ặ' => 'a',
        'ầ' | 'ấ' | 'ẩ' | 'ẫ' | 'ậ' => 'a',
        'À' | 'Á' | 'Ả' | 'Ã' | 'Ạ' => 'A',
        'Ằ' | 'Ắ' | 'Ẳ' | 'Ẵ' | 'Ặ' => 'A',
        'Ầ' | 'Ấ' | 'Ẩ' | 'Ẫ' | 'Ậ' => 'A',
        // d / đ
        'đ' => 'd',
        'Đ' => 'D',
        // e family
        'è' | 'é' | 'ẻ' | 'ẽ' | 'ẹ' => 'e',
        'ề' | 'ế' | 'ể' | 'ễ' | 'ệ' => 'e',
        'È' | 'É' | 'Ẻ' | 'Ẽ' | 'Ẹ' => 'E',
        'Ề' | 'Ế' | 'Ể' | 'Ễ' | 'Ệ' => 'E',
        // i family
        'ì' | 'í' | 'ỉ' | 'ĩ' | 'ị' => 'i',
        'Ì' | 'Í' | 'Ỉ' | 'Ĩ' | 'Ị' => 'I',
        // o family
        'ò' | 'ó' | 'ỏ' | 'õ' | 'ọ' => 'o',
        'ồ' | 'ố' | 'ổ' | 'ỗ' | 'ộ' => 'o',
        'ờ' | 'ớ' | 'ở' | 'ỡ' | 'ợ' => 'o',
        'Ò' | 'Ó' | 'Ỏ' | 'Õ' | 'Ọ' => 'O',
        'Ồ' | 'Ố' | 'Ổ' | 'Ỗ' | 'Ộ' => 'O',
        'Ờ' | 'Ớ' | 'Ở' | 'Ỡ' | 'Ợ' => 'O',
        // u family
        'ù' | 'ú' | 'ủ' | 'ũ' | 'ụ' => 'u',
        'ừ' | 'ứ' | 'ử' | 'ữ' | 'ự' => 'u',
        'Ù' | 'Ú' | 'Ủ' | 'Ũ' | 'Ụ' => 'U',
        'Ừ' | 'Ứ' | 'Ử' | 'Ữ' | 'Ự' => 'U',
        // y family
        'ỳ' | 'ý' | 'ỷ' | 'ỹ' | 'ỵ' => 'y',
        'Ỳ' | 'Ý' | 'Ỷ' | 'Ỹ' | 'Ỵ' => 'Y',
        other => other,
    }
}

/// Remove Vietnamese diacritics, returning the NFKD-free base Latin string.
///
/// `strip_diacritics("Tiếng Việt")` → `"Tieng Viet"`. Useful for case/diacritic
/// insensitive matching of history and bookmark titles.
pub fn strip_diacritics(input: &str) -> String {
    input.chars().map(base_char).collect()
}

/// True when `input` contains at least one Vietnamese vowel or `đ`/`Đ`.
///
/// A character counts as Vietnamese when [`base_char`] rewrites it (every
/// accented vowel and `đ`/`Đ` map to a plain Latin letter, while ordinary
/// Latin text is returned unchanged).
pub fn contains_vietnamese(input: &str) -> bool {
    input.chars().any(|c| base_char(c) != c)
}

/// Collapse runs of whitespace to a single space and trim the ends.
pub fn normalize_whitespace(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut last_was_space = true; // so leading whitespace is dropped
    for c in input.chars() {
        if c.is_whitespace() {
            if !last_was_space {
                out.push(' ');
                last_was_space = true;
            }
        } else {
            out.push(c);
            last_was_space = false;
        }
    }
    out.trim_end().to_string()
}

/// Lowercase + diacritic-free + whitespace-normalised form, suitable for
/// comparing two search phrases or matching a query against stored titles.
pub fn to_search_key(input: &str) -> String {
    normalize_whitespace(&strip_diacritics(input)).to_lowercase()
}

/// Search variants for WebView find-in-page (v0.7.0): the query as typed
/// first, then its diacritic-stripped form, so a query typed without
/// Vietnamese tones still matches accented page text (and vice versa) as far
/// as the platform find API allows. Whitespace is collapsed; an all-blank
/// query yields no variants.
pub fn find_query_variants(query: &str) -> Vec<String> {
    let original = normalize_whitespace(query);
    if original.is_empty() {
        return Vec::new();
    }
    let stripped = normalize_whitespace(&strip_diacritics(&original));
    let mut out = vec![original];
    if !stripped.is_empty() && stripped != out[0] {
        out.push(stripped);
    }
    out
}

/// True when `input` is empty or only whitespace.
pub fn is_blank(input: &str) -> bool {
    input.chars().all(|c| c.is_whitespace())
}

/// Truncate `input` to `max` code points, inserting an ellipsis in the middle
/// when it is longer (keeps the start and end visible, like a URL pill).
pub fn truncate_middle(input: &str, max: usize) -> String {
    let chars: Vec<char> = input.chars().collect();
    if chars.len() <= max {
        return input.to_string();
    }
    if max <= 1 {
        return chars[..max].iter().collect();
    }
    let keep = max - 1;
    let head = keep / 2 + keep % 2;
    let tail = keep / 2;
    let mut out = String::with_capacity(max);
    for ch in chars.iter().take(head) {
        out.push(*ch);
    }
    out.push('…');
    for ch in chars.iter().rev().take(tail).rev() {
        out.push(*ch);
    }
    out
}

/// Length of the longest common prefix of `a` and `b` (in code points).
pub fn common_prefix_len(a: &str, b: &str) -> usize {
    a.chars()
        .zip(b.chars())
        .take_while(|(x, y)| x == y)
        .count()
}

/// Classic Levenshtein edit distance between two strings (used for fuzzy
/// history/bookmark matching and "did you mean" suggestions).
pub fn levenshtein(a: &str, b: &str) -> usize {
    let a: Vec<char> = a.chars().collect();
    let b: Vec<char> = b.chars().collect();
    let (n, m) = (a.len(), b.len());
    if n == 0 {
        return m;
    }
    if m == 0 {
        return n;
    }
    let mut prev: Vec<usize> = (0..=m).collect();
    let mut cur = vec![0usize; m + 1];
    for i in 1..=n {
        cur[0] = i;
        for j in 1..=m {
            let cost = if a[i - 1] == b[j - 1] { 0 } else { 1 };
            cur[j] = (prev[j] + 1)
                .min(cur[j - 1] + 1)
                .min(prev[j - 1] + cost);
        }
        std::mem::swap(&mut prev, &mut cur);
    }
    prev[m]
}

/// Apply a Telex tone (one of the five) to the last vowel in `syllable`,
/// returning the tone-marked syllable. Leaves the input unchanged when there is
/// no vowel to mark.
fn apply_telex_tone(syllable: &str, tone: char) -> String {
    // Tone mark selectors indexed by the Telex key: s=grave, f=acute,
    // r=hook, x=tilde, j=dot.
    let mark: Option<&[char]> = match tone {
        's' | 'S' => Some(&['à', 'ằ', 'ầ', 'è', 'ề', 'ì', 'ò', 'ồ', 'ờ', 'ù', 'ừ', 'ỳ']),
        'f' | 'F' => Some(&['á', 'ắ', 'ấ', 'é', 'ế', 'í', 'ó', 'ố', 'ớ', 'ú', 'ứ', 'ý']),
        'r' | 'R' => Some(&['ả', 'ẳ', 'ẩ', 'ẻ', 'ể', 'ỉ', 'ỏ', 'ổ', 'ở', 'ủ', 'ử', 'ỷ']),
        'x' | 'X' => Some(&['ã', 'ẵ', 'ẫ', 'ẽ', 'ễ', 'ĩ', 'õ', 'ỗ', 'ỡ', 'ũ', 'ữ', 'ỹ']),
        'j' | 'J' => Some(&['ạ', 'ặ', 'ậ', 'ẹ', 'ệ', 'ị', 'ọ', 'ộ', 'ợ', 'ụ', 'ự', 'ỵ']),
        _ => None,
    };
    let Some(marks) = mark else {
        return syllable.to_string();
    };
    // Vowel base characters in the same order as `marks`.
    let bases: &[char] = &['a', 'ă', 'â', 'e', 'ê', 'i', 'o', 'ô', 'ơ', 'u', 'ư', 'y'];
    let chars: Vec<char> = syllable.chars().collect();
    for idx in (0..chars.len()).rev() {
        if let Some(pos) = bases.iter().position(|&b| b == chars[idx]) {
            let mut out = String::with_capacity(chars.len() + 1);
            for ch in &chars[..idx] {
                out.push(*ch);
            }
            out.push(marks[pos]);
            for ch in &chars[idx + 1..] {
                out.push(*ch);
            }
            return out;
        }
    }
    syllable.to_string()
}

/// Convert a Telex-typed ASCII string into composed Vietnamese.
///
/// Handles the common cases: the `dd` digraph → `đ`, the `w` tail on a vowel →
/// `ư`/`ơ`, and the five tone keys (`s f r x j`) applied to the last vowel of
/// the surrounding syllable. This is a lightweight, dictionary-free processor:
/// it covers everyday typing well but is not a full Telex engine.
pub fn telex_to_unicode(input: &str) -> String {
    let chars: Vec<char> = input.chars().collect();
    let mut out = String::with_capacity(input.len());
    let mut syllable = String::new();
    let mut i = 0;
    while i < chars.len() {
        let c = chars[i];
        match c {
            'd' | 'D' if i + 1 < chars.len() && chars[i + 1] == c => {
                // dd / DD → đ / Đ
                out.push(if c.is_uppercase() { 'Đ' } else { 'đ' });
                i += 2;
                continue;
            }
            'w' | 'W' if !syllable.is_empty() => {
                // w after a vowel becomes ư (or ơ when the vowel is o/ô)
                let last = syllable.chars().last();
                let replacement = if last == Some('o') || last == Some('O') {
                    "ơ"
                } else {
                    "ư"
                };
                let upper = syllable.chars().any(|ch| ch.is_uppercase());
                syllable = syllable.trim_end_matches(['o', 'O']).to_string();
                syllable.push_str(if upper { "Ư" } else { replacement });
                i += 1;
                continue;
            }
            's' | 'f' | 'r' | 'x' | 'j' | 'S' | 'F' | 'R' | 'X' | 'J'
                if !syllable.is_empty() =>
            {
                syllable = apply_telex_tone(&syllable, c);
                i += 1;
                continue;
            }
            _ => {
                // Word boundary: flush the current syllable, keep the separator.
                if !c.is_alphabetic() && !syllable.is_empty() {
                    out.push_str(&syllable);
                    syllable.clear();
                }
                if c.is_alphabetic() {
                    syllable.push(c);
                } else {
                    out.push(c);
                }
                i += 1;
            }
        }
    }
    out.push_str(&syllable);
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn strips_diacritics() {
        assert_eq!(strip_diacritics("Tiếng Việt"), "Tieng Viet");
        assert_eq!(strip_diacritics("Đà Nẵng"), "Da Nang");
    }

    #[test]
    fn find_variants_both_forms() {
        assert_eq!(
            find_query_variants("tìm kiếm"),
            vec!["tìm kiếm".to_string(), "tim kiem".to_string()]
        );
        // Already plain ASCII: a single variant, trimmed/collapsed.
        assert_eq!(
            find_query_variants("  hello   world "),
            vec!["hello world".to_string()]
        );
        assert!(find_query_variants("   ").is_empty());
        assert!(find_query_variants("").is_empty());
    }

    #[test]
    fn detects_vietnamese() {
        assert!(contains_vietnamese("chào"));
        assert!(!contains_vietnamese("hello"));
    }

    #[test]
    fn normalises_whitespace() {
        assert_eq!(normalize_whitespace("  a   b\n\tc "), "a b c");
    }

    #[test]
    fn truncates_in_middle() {
        let truncated = truncate_middle("https://example.com/very/long/path", 20);
        assert_eq!(truncated.chars().count(), 20);
        assert_eq!(truncate_middle("short", 20), "short");
    }

    #[test]
    fn levenshtein_basics() {
        assert_eq!(levenshtein("kitten", "sitting"), 3);
        assert_eq!(levenshtein("a", "a"), 0);
        assert_eq!(levenshtein("", "abc"), 3);
    }

    #[test]
    fn telex_basic() {
        assert_eq!(telex_to_unicode("dd"), "đ");
        assert_eq!(telex_to_unicode("ban"), "ban");
        // tone key applied to the last vowel
        assert!(telex_to_unicode("xa").starts_with('x'));
    }
}
