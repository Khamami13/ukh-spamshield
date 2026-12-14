//! Inti logika UKH SpamShield — murni, tanpa dependensi, mudah diuji.
//!
//! Keputusan: Allow (lewat), Silence (bisukan), Reject (tolak).
//! Urutan aturan:
//! 1. Daftar putih (kontak / nomor yang pernah dihubungi) -> Allow.
//! 2. Tag lokal "aman" (mis. HRD) -> Allow; tag "penipuan"/"telemarketing" -> Reject.
//! 3. Awalan nomor yang diblokir -> Reject.
//! 4. Nomor tak dikenal -> Silence atau Reject sesuai mode; dikenal -> Allow.

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Decision {
    Allow,
    Silence,
    Reject,
}

impl Decision {
    pub fn as_str(&self) -> &'static str {
        match self {
            Decision::Allow => "ALLOW",
            Decision::Silence => "SILENCE",
            Decision::Reject => "REJECT",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UnknownMode {
    /// Nomor tak dikenal dibisukan (notifikasi tetap muncul) — aman saat menunggu HRD.
    Silence,
    /// Nomor tak dikenal langsung ditolak.
    Reject,
    /// Nomor tak dikenal dibiarkan lewat (hanya aturan awalan/tag yang bekerja).
    Allow,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Verdict {
    pub decision: Decision,
    pub reason: String,
    pub normalized: String,
}

/// Normalisasi nomor Indonesia: buang pemisah, +62/62 -> 0.
pub fn normalize(raw: &str) -> String {
    let mut s: String = raw.chars().filter(|c| c.is_ascii_digit() || *c == '+').collect();
    if let Some(rest) = s.strip_prefix("+62") {
        s = format!("0{rest}");
    } else if let Some(rest) = s.strip_prefix("62") {
        // Hanya anggap kode negara bila sisanya masuk akal sebagai nomor lokal.
        if rest.len() >= 8 {
            s = format!("0{rest}");
        }
    }
    s.retain(|c| c.is_ascii_digit());
    s
}

/// Tag lokal ala label komunitas (disimpan di perangkat, bukan data GetContact).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Tag {
    pub number: String, // ternormalisasi
    pub label: String,  // mis. "telemarketing", "penipuan", "HRD", "aman"
}

fn tag_is_safe(label: &str) -> bool {
    matches!(
        label.trim().to_ascii_lowercase().as_str(),
        "aman" | "hrd" | "keluarga" | "kerja" | "penting"
    )
}

fn tag_is_spam(label: &str) -> bool {
    matches!(
        label.trim().to_ascii_lowercase().as_str(),
        "penipuan" | "telemarketing" | "spam" | "pinjol" | "asuransi" | "scam"
    )
}

#[derive(Debug, Clone)]
pub struct Rules {
    /// Awalan nomor yang diblokir, ternormalisasi (mis. "021308155").
    pub blocked_prefixes: Vec<String>,
    /// Nomor daftar putih ternormalisasi (kontak dsb).
    pub whitelist: Vec<String>,
    pub tags: Vec<Tag>,
    pub unknown_mode: UnknownMode,
}

impl Default for Rules {
    fn default() -> Self {
        Self {
            blocked_prefixes: vec!["021308155".to_string()],
            whitelist: Vec::new(),
            tags: Vec::new(),
            unknown_mode: UnknownMode::Silence,
        }
    }
}

/// Nilai satu panggilan masuk.
/// `known` = nomor ada di kontak / pernah dihubungi (dicek shell Kotlin).
pub fn evaluate(raw_number: &str, known: bool, rules: &Rules) -> Verdict {
    let n = normalize(raw_number);
    let verdict = |decision, reason: String| Verdict {
        decision,
        reason,
        normalized: n.clone(),
    };

    if n.is_empty() {
        return verdict(Decision::Silence, "nomor kosong/tersembunyi".into());
    }
    if known || rules.whitelist.iter().any(|w| normalize(w) == n) {
        return verdict(Decision::Allow, "daftar putih/kontak".into());
    }
    if let Some(tag) = rules.tags.iter().find(|t| normalize(&t.number) == n) {
        if tag_is_safe(&tag.label) {
            return verdict(Decision::Allow, format!("tag lokal: {}", tag.label));
        }
        if tag_is_spam(&tag.label) {
            return verdict(Decision::Reject, format!("tag lokal: {}", tag.label));
        }
        return verdict(
            Decision::Silence,
            format!("tag lokal (netral): {}", tag.label),
        );
    }
    if let Some(p) = rules
        .blocked_prefixes
        .iter()
        .map(|p| normalize(p))
        .find(|p| !p.is_empty() && n.starts_with(p.as_str()))
    {
        return verdict(Decision::Reject, format!("awalan diblokir: {p}"));
    }
    match rules.unknown_mode {
        UnknownMode::Silence => verdict(Decision::Silence, "nomor tak dikenal (mode bisukan)".into()),
        UnknownMode::Reject => verdict(Decision::Reject, "nomor tak dikenal (mode tolak)".into()),
        UnknownMode::Allow => verdict(Decision::Allow, "nomor tak dikenal (mode lewat)".into()),
    }
}

// ---------- Impor/ekspor JSON (tanpa dependensi) ----------

fn json_escape(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for c in s.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u{:04x}", c as u32)),
            c => out.push(c),
        }
    }
    out
}

/// Ekspor awalan + tag sebagai JSON yang bisa dibagikan.
pub fn export_json(rules: &Rules) -> String {
    let prefixes: Vec<String> = rules
        .blocked_prefixes
        .iter()
        .map(|p| format!("\"{}\"", json_escape(&normalize(p))))
        .collect();
    let tags: Vec<String> = rules
        .tags
        .iter()
        .map(|t| {
            format!(
                "{{\"number\":\"{}\",\"label\":\"{}\"}}",
                json_escape(&normalize(&t.number)),
                json_escape(&t.label)
            )
        })
        .collect();
    format!(
        "{{\"app\":\"UKH SpamShield\",\"version\":1,\"blocked_prefixes\":[{}],\"tags\":[{}]}}",
        prefixes.join(","),
        tags.join(",")
    )
}

/// Parser JSON sangat kecil khusus format ekspor di atas.
/// Mengembalikan (awalan, tag). Toleran terhadap spasi/urutan kunci.
pub fn import_json(json: &str) -> Result<(Vec<String>, Vec<Tag>), String> {
    fn strings_in_array(json: &str, key: &str) -> Vec<String> {
        let Some(kpos) = json.find(&format!("\"{key}\"")) else {
            return Vec::new();
        };
        let Some(bpos) = json[kpos..].find('[') else {
            return Vec::new();
        };
        let start = kpos + bpos + 1;
        let mut depth = 1i32;
        let mut end = json.len();
        for (i, c) in json[start..].char_indices() {
            match c {
                '[' | '{' => depth += 1,
                ']' | '}' => {
                    depth -= 1;
                    if depth == 0 {
                        end = start + i;
                        break;
                    }
                }
                _ => {}
            }
        }
        extract_strings(&json[start..end])
    }

    fn extract_strings(s: &str) -> Vec<String> {
        let mut out = Vec::new();
        let mut chars = s.chars().peekable();
        while let Some(c) = chars.next() {
            if c != '"' {
                continue;
            }
            let mut cur = String::new();
            while let Some(c) = chars.next() {
                match c {
                    '\\' => match chars.next() {
                        Some('n') => cur.push('\n'),
                        Some('r') => cur.push('\r'),
                        Some('t') => cur.push('\t'),
                        Some(other) => cur.push(other),
                        None => {}
                    },
                    '"' => break,
                    c => cur.push(c),
                }
            }
            out.push(cur);
        }
        out
    }

    if !json.contains("blocked_prefixes") && !json.contains("tags") {
        return Err("JSON tidak memuat blocked_prefixes/tags".into());
    }
    let prefixes: Vec<String> = strings_in_array(json, "blocked_prefixes")
        .into_iter()
        .map(|p| normalize(&p))
        .filter(|p| !p.is_empty())
        .collect();

    // Tag: pasangan "number"/"label" berurutan di array tags.
    let tag_strings = strings_in_array(json, "tags");
    let mut tags = Vec::new();
    let mut i = 0;
    while i < tag_strings.len() {
        if tag_strings[i] == "number" && i + 3 < tag_strings.len() + 1 && i + 1 < tag_strings.len() {
            let number = normalize(&tag_strings[i + 1]);
            // cari label setelahnya
            let mut label = String::new();
            let mut j = i + 2;
            while j + 1 < tag_strings.len() + 1 && j < tag_strings.len() {
                if tag_strings[j] == "label" && j + 1 < tag_strings.len() {
                    label = tag_strings[j + 1].clone();
                    break;
                }
                j += 1;
            }
            if !number.is_empty() {
                tags.push(Tag { number, label });
            }
            i += 2;
        } else {
            i += 1;
        }
    }
    Ok((prefixes, tags))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rules() -> Rules {
        Rules::default()
    }

    #[test]
    fn normalisasi_plus62_dan_62() {
        assert_eq!(normalize("+62 213-0815-504"), "02130815504");
        assert_eq!(normalize("622130815506"), "02130815506");
        assert_eq!(normalize("021 3554 0646"), "02135540646");
        assert_eq!(normalize("+62 812-7191-6167"), "081271916167");
    }

    #[test]
    fn awalan_call_center_ditolak() {
        let v = evaluate("+622130815504", false, &rules());
        assert_eq!(v.decision, Decision::Reject);
        assert!(v.reason.contains("021308155"));
        // line sebelahnya juga kena
        assert_eq!(
            evaluate("02130815509", false, &rules()).decision,
            Decision::Reject
        );
    }

    #[test]
    fn kontak_selalu_lewat_meski_awalan_diblokir() {
        assert_eq!(
            evaluate("+622130815504", true, &rules()).decision,
            Decision::Allow
        );
    }

    #[test]
    fn daftar_putih_lewat() {
        let mut r = rules();
        r.whitelist.push("+62 812-0000-1111".into());
        assert_eq!(evaluate("081200001111", false, &r).decision, Decision::Allow);
    }

    #[test]
    fn tak_dikenal_sesuai_mode() {
        let mut r = rules();
        assert_eq!(evaluate("02135540646", false, &r).decision, Decision::Silence);
        r.unknown_mode = UnknownMode::Reject;
        assert_eq!(evaluate("02135540646", false, &r).decision, Decision::Reject);
        r.unknown_mode = UnknownMode::Allow;
        assert_eq!(evaluate("02135540646", false, &r).decision, Decision::Allow);
    }

    #[test]
    fn tag_lokal_menentukan() {
        let mut r = rules();
        r.tags.push(Tag {
            number: "02135540646".into(),
            label: "penipuan".into(),
        });
        r.tags.push(Tag {
            number: "081299988877".into(),
            label: "HRD".into(),
        });
        let v = evaluate("+622135540646", false, &r);
        assert_eq!(v.decision, Decision::Reject);
        assert!(v.reason.contains("penipuan"));
        assert_eq!(
            evaluate("081299988877", false, &r).decision,
            Decision::Allow
        );
    }

    #[test]
    fn nomor_kosong_dibisukan() {
        assert_eq!(evaluate("", false, &rules()).decision, Decision::Silence);
    }

    #[test]
    fn ekspor_impor_json_roundtrip() {
        let mut r = rules();
        r.blocked_prefixes.push("0213554".into());
        r.tags.push(Tag {
            number: "+622135540646".into(),
            label: "telemarketing \"asuransi\"".into(),
        });
        let json = export_json(&r);
        let (prefixes, tags) = import_json(&json).unwrap();
        assert_eq!(prefixes, vec!["021308155".to_string(), "0213554".into()]);
        assert_eq!(tags.len(), 1);
        assert_eq!(tags[0].number, "02135540646");
        assert_eq!(tags[0].label, "telemarketing \"asuransi\"");
    }

    #[test]
    fn impor_json_invalid_error() {
        assert!(import_json("{}").is_err());
    }
}
