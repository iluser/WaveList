//! Romanisasi lokal lirik: Hangul (dekomposisi suku kata), Kana
//! (Hepburn), Kiril, Arab (kerangka konsonan + harakat bila ditulis).
//! Dipindahkan dari Android LyricsTranslate.kt supaya desktop punya
//! romanisasi yang sama. Hanzi TIDAK diromanisasi: pinyin yang benar
//! butuh kamus per karakter yang besar; karakter tak dikenal
//! diteruskan apa adanya.

fn is_hangul(c: char) -> bool {
    ('\u{AC00}'..='\u{D7A3}').contains(&c)
}

fn is_kana(c: char) -> bool {
    ('\u{3040}'..='\u{30FF}').contains(&c) || ('\u{31F0}'..='\u{31FF}').contains(&c)
}

fn is_cyrillic(c: char) -> bool {
    ('\u{0400}'..='\u{04FF}').contains(&c)
}

fn is_arabic(c: char) -> bool {
    ('\u{0600}'..='\u{06FF}').contains(&c)
        || ('\u{0750}'..='\u{077F}').contains(&c)
        || ('\u{FB50}'..='\u{FDFF}').contains(&c)
        || ('\u{FE70}'..='\u{FEFF}').contains(&c)
}

fn has_romanizable(text: &str) -> bool {
    text.chars()
        .any(|c| is_hangul(c) || is_kana(c) || is_cyrillic(c) || is_arabic(c))
}

/// Romanisasi satu baris. String kosong bila baris tidak mengandung
/// aksara yang didukung (baris Latin murni tidak perlu baris kedua).
pub(crate) fn romanize_line_impl(text: &str) -> String {
    if !has_romanizable(text) {
        return String::new();
    }
    let chars: Vec<char> = text.chars().collect();
    let mut out = String::new();
    let mut i = 0;
    while i < chars.len() {
        let c = chars[i];
        if is_hangul(c) {
            out.push_str(&hangul_syllable(c));
            i += 1;
        } else if is_kana(c) {
            let (roman, consumed) = romanize_kana_run(&chars, i);
            out.push_str(&roman);
            i += consumed;
        } else if is_cyrillic(c) {
            out.push_str(&cyrillic_char(c));
            i += 1;
        } else if is_arabic(c) {
            let (roman, consumed) = romanize_arabic_run(&chars, i);
            out.push_str(&roman);
            i += consumed;
        } else {
            out.push(c);
            i += 1;
        }
    }
    // Rapikan spasi ganda bekas karakter yang romanisasinya kosong.
    let collapsed = out.split_whitespace().collect::<Vec<_>>().join(" ");
    collapsed
}

// --- Hangul: dekomposisi suku kata, ejaan mendekati bunyi (tanpa
// aturan perubahan bunyi antar-suku-kata — perkiraan yang terbaca,
// bukan transkripsi fonetik resmi). ----------------------------------

const HANGUL_INITIAL: [&str; 19] = [
    "g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t",
    "p", "h",
];
const HANGUL_MEDIAL: [&str; 21] = [
    "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo",
    "we", "wi", "yu", "eu", "ui", "i",
];
const HANGUL_FINAL: [&str; 28] = [
    "", "k", "k", "k", "n", "n", "n", "t", "l", "k", "m", "l", "l", "l", "p", "l", "m", "p",
    "p", "t", "t", "ng", "t", "t", "k", "t", "p", "h",
];

fn hangul_syllable(c: char) -> String {
    let s = c as usize - 0xAC00;
    let initial = s / (21 * 28);
    let medial = (s / 28) % 21;
    let fin = s % 28;
    format!("{}{}{}", HANGUL_INITIAL[initial], HANGUL_MEDIAL[medial], HANGUL_FINAL[fin])
}

// --- Kana: Hepburn. Katakana dinormalkan ke hiragana dulu. ----------

fn kana_roman(c: char) -> Option<&'static str> {
    Some(match c {
        'あ' => "a", 'い' => "i", 'う' => "u", 'え' => "e", 'お' => "o",
        'か' => "ka", 'き' => "ki", 'く' => "ku", 'け' => "ke", 'こ' => "ko",
        'さ' => "sa", 'し' => "shi", 'す' => "su", 'せ' => "se", 'そ' => "so",
        'た' => "ta", 'ち' => "chi", 'つ' => "tsu", 'て' => "te", 'と' => "to",
        'な' => "na", 'に' => "ni", 'ぬ' => "nu", 'ね' => "ne", 'の' => "no",
        'は' => "ha", 'ひ' => "hi", 'ふ' => "fu", 'へ' => "he", 'ほ' => "ho",
        'ま' => "ma", 'み' => "mi", 'む' => "mu", 'め' => "me", 'も' => "mo",
        'や' => "ya", 'ゆ' => "yu", 'よ' => "yo",
        'ら' => "ra", 'り' => "ri", 'る' => "ru", 'れ' => "re", 'ろ' => "ro",
        'わ' => "wa", 'を' => "o", 'ん' => "n",
        'が' => "ga", 'ぎ' => "gi", 'ぐ' => "gu", 'げ' => "ge", 'ご' => "go",
        'ざ' => "za", 'じ' => "ji", 'ず' => "zu", 'ぜ' => "ze", 'ぞ' => "zo",
        'だ' => "da", 'ぢ' => "ji", 'づ' => "zu", 'で' => "de", 'ど' => "do",
        'ば' => "ba", 'び' => "bi", 'ぶ' => "bu", 'べ' => "be", 'ぼ' => "bo",
        'ぱ' => "pa", 'ぴ' => "pi", 'ぷ' => "pu", 'ぺ' => "pe", 'ぽ' => "po",
        'ぁ' => "a", 'ぃ' => "i", 'ぅ' => "u", 'ぇ' => "e", 'ぉ' => "o", 'ゎ' => "wa",
        'ゐ' => "i", 'ゑ' => "e",
        _ => return None,
    })
}

fn to_hiragana(c: char) -> char {
    if ('\u{30A1}'..='\u{30F6}').contains(&c) {
        char::from_u32(c as u32 - 0x60).unwrap_or(c)
    } else {
        c
    }
}

/// Romanisasi rentetan kana mulai `start`; hasil + jumlah karakter terpakai.
fn romanize_kana_run(chars: &[char], start: usize) -> (String, usize) {
    let mut out = String::new();
    let mut i = start;
    let mut double_next = false;
    while i < chars.len() && is_kana(chars[i]) {
        let c = to_hiragana(chars[i]);
        match c {
            'っ' => {
                double_next = true;
                i += 1;
            }
            'ー' => {
                // Vokal panjang: ulangi vokal terakhir.
                if let Some(v) = out.chars().rev().find(|ch| "aiueo".contains(*ch)) {
                    out.push(v);
                }
                i += 1;
            }
            'ゃ' | 'ゅ' | 'ょ' => {
                // Yoon tanpa kana dasar (jarang): bunyi y-nya saja.
                out.push_str(match c {
                    'ゃ' => "ya",
                    'ゅ' => "yu",
                    _ => "yo",
                });
                i += 1;
            }
            _ => {
                let Some(base) = kana_roman(c) else {
                    out.push(chars[i]);
                    i += 1;
                    continue;
                };
                let mut roman = base.to_string();
                let next = chars.get(i + 1).map(|&n| to_hiragana(n));
                if matches!(next, Some('ゃ') | Some('ゅ') | Some('ょ')) {
                    let vowel = match next {
                        Some('ゃ') => "a",
                        Some('ゅ') => "u",
                        _ => "o",
                    };
                    roman = if let Some(stem) = roman.strip_suffix("shi") {
                        format!("{stem}sh{vowel}")
                    } else if let Some(stem) = roman.strip_suffix("chi") {
                        format!("{stem}ch{vowel}")
                    } else if let Some(stem) = roman.strip_suffix("ji") {
                        format!("{stem}j{vowel}")
                    } else if let Some(stem) = roman.strip_suffix('i') {
                        format!("{stem}y{vowel}")
                    } else {
                        roman
                    };
                    i += 1;
                } else if matches!(next, Some('ぁ') | Some('ぃ') | Some('ぅ') | Some('ぇ') | Some('ぉ')) {
                    // Kombinasi asing: ふぁ fa, てぃ ti, うぃ wi, dsb.
                    let small_vowel = next.and_then(kana_roman).unwrap_or("");
                    let stem = roman.trim_end_matches(|ch| "aiueo".contains(ch));
                    roman = format!("{stem}{small_vowel}");
                    if roman == format!("u{small_vowel}") {
                        roman = format!("w{small_vowel}");
                    }
                    i += 1;
                }
                if double_next {
                    // Sokuon: gandakan konsonan awal (がっこう gakkou);
                    // sebelum ch- menjadi t (まっちゃ matcha).
                    if roman.starts_with("ch") {
                        out.push('t');
                    } else if let Some(first) = roman.chars().next() {
                        if !"aiueon".contains(first) {
                            out.push(first);
                        }
                    }
                    double_next = false;
                }
                out.push_str(&roman);
                i += 1;
            }
        }
    }
    (out, i - start)
}

// --- Kiril -----------------------------------------------------------

fn cyrillic_char(c: char) -> String {
    let lower = c.to_lowercase().next().unwrap_or(c);
    let roman = match lower {
        'а' => "a", 'б' => "b", 'в' => "v", 'г' => "g", 'д' => "d",
        'е' => "e", 'ё' => "yo", 'ж' => "zh", 'з' => "z", 'и' => "i",
        'й' => "y", 'к' => "k", 'л' => "l", 'м' => "m", 'н' => "n",
        'о' => "o", 'п' => "p", 'р' => "r", 'с' => "s", 'т' => "t",
        'у' => "u", 'ф' => "f", 'х' => "kh", 'ц' => "ts", 'ч' => "ch",
        'ш' => "sh", 'щ' => "shch", 'ъ' => "", 'ы' => "y", 'ь' => "",
        'э' => "e", 'ю' => "yu", 'я' => "ya",
        // Ukraina / Belarusia / Serbia / Makedonia yang umum.
        'є' => "ye", 'і' => "i", 'ї' => "yi", 'ґ' => "g", 'ў' => "u",
        'ђ' => "dj", 'ѓ' => "gj", 'ѕ' => "dz", 'ј' => "j", 'љ' => "lj",
        'њ' => "nj", 'ћ' => "c", 'ќ' => "kj", 'џ' => "dzh",
        _ => return c.to_string(),
    };
    if c.is_uppercase() && !roman.is_empty() {
        let mut chars = roman.chars();
        let first = chars.next().unwrap().to_uppercase().collect::<String>();
        format!("{first}{}", chars.collect::<String>())
    } else {
        roman.to_string()
    }
}

// --- Arab: kerangka konsonan + harakat bila ditulis. -----------------

fn arabic_roman(c: char) -> Option<&'static str> {
    Some(match c {
        'ا' => "a", 'ب' => "b", 'ت' => "t", 'ث' => "th", 'ج' => "j",
        'ح' => "h", 'خ' => "kh", 'د' => "d", 'ذ' => "dh", 'ر' => "r",
        'ز' => "z", 'س' => "s", 'ش' => "sh", 'ص' => "s", 'ض' => "d",
        'ط' => "t", 'ظ' => "z", 'ع' => "'", 'غ' => "gh", 'ف' => "f",
        'ق' => "q", 'ك' => "k", 'ل' => "l", 'م' => "m", 'ن' => "n",
        'ه' => "h", 'و' => "w", 'ي' => "y", 'ة' => "h", 'ى' => "a",
        'ؤ' => "'", 'ئ' => "'", 'آ' => "a", 'أ' => "a", 'إ' => "i",
        'ء' => "'", 'پ' => "p", 'چ' => "ch", 'گ' => "g", 'ڤ' => "v",
        'ٹ' => "t", 'ڈ' => "d", 'ڑ' => "r", 'ے' => "e",
        // Harakat (vokal pendek yang ditulis).
        'ً' => "an", 'ٌ' => "un", 'ٍ' => "in",
        'َ' => "a", 'ُ' => "u", 'ِ' => "i", 'ْ' => "", 'ٰ' => "a",
        _ => return None,
    })
}

fn romanize_arabic_run(chars: &[char], start: usize) -> (String, usize) {
    let mut out = String::new();
    let mut i = start;
    while i < chars.len() && is_arabic(chars[i]) {
        let c = chars[i];
        if c == 'ّ' {
            // Syaddah: gandakan konsonan terakhir.
            if let Some(last) = out.chars().last() {
                if last.is_alphabetic() {
                    out.push(last);
                }
            }
        } else if let Some(roman) = arabic_roman(c) {
            out.push_str(roman);
        } else {
            // Huruf/tanda baca Arab tak dikenal diteruskan apa adanya.
            out.push(c);
        }
        i += 1;
    }
    (out, i - start)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn romanize_hangul_kana_kiril_arab() {
        // Hangul: 사랑 = sarang, 안녕 = annyeong (perkiraan dekomposisi).
        assert_eq!(romanize_line_impl("사랑"), "sarang");
        assert_eq!(romanize_line_impl("안녕"), "annyeong");
        // Kana Hepburn + yoon + sokuon + vokal panjang.
        assert_eq!(romanize_line_impl("ありがとう"), "arigatou");
        assert_eq!(romanize_line_impl("きゃく"), "kyaku");
        assert_eq!(romanize_line_impl("がっこう"), "gakkou");
        assert_eq!(romanize_line_impl("まっちゃ"), "matcha");
        assert_eq!(romanize_line_impl("カタカナ"), "katakana");
        assert_eq!(romanize_line_impl("ずっと"), "zutto");
        // Kiril.
        assert_eq!(romanize_line_impl("привет"), "privet");
        assert_eq!(romanize_line_impl("Любовь"), "Lyubov");
        // Arab: kerangka konsonan (vokal pendek tak ditulis).
        assert_eq!(romanize_line_impl("سلام"), "slam");
        assert_eq!(romanize_line_impl("حبيبي"), "hbyby");
        // Campuran Latin dipertahankan.
        assert_eq!(romanize_line_impl("사랑해 baby"), "saranghae baby");
        // Latin murni / Hanzi: tidak ada romanisasi.
        assert_eq!(romanize_line_impl("teh hijau"), "");
        assert_eq!(romanize_line_impl("我爱你"), "");
        assert_eq!(romanize_line_impl(""), "");
    }
}
