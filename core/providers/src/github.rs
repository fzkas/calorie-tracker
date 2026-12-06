//! In-app update check: reads GitHub's "latest release" answer and decides if it is newer.
//!
//! The app (Kotlin) fetches `latest_release_url(repo)` and installs the APK; this module only builds
//! the URL, parses the JSON and compares versions.

use serde::Deserialize;

/// What the app shows and downloads when a newer release exists.
#[derive(Debug, Clone, PartialEq)]
pub struct Release {
    /// Without the leading "v", e.g. "0.2.0".
    pub version: String,
    pub apk_url: String,
    pub apk_size: u64,
    /// Release notes as written on GitHub (Markdown), may be empty.
    pub notes: String,
    pub page_url: String,
}

#[derive(Deserialize)]
struct Json {
    tag_name: String,
    #[serde(default)]
    body: Option<String>,
    #[serde(default)]
    html_url: String,
    #[serde(default)]
    draft: bool,
    #[serde(default)]
    prerelease: bool,
    #[serde(default)]
    assets: Vec<Asset>,
}

#[derive(Deserialize)]
struct Asset {
    name: String,
    browser_download_url: String,
    #[serde(default)]
    size: u64,
}

/// `owner/name` → the API URL of its latest (non-draft, non-prerelease) release.
pub fn latest_release_url(repo: &str) -> Option<String> {
    let valid = |s: &str| {
        !s.is_empty()
            && s.chars()
                .all(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '_' | '.'))
    };
    let (owner, name) = repo.split_once('/')?;
    (valid(owner) && valid(name))
        .then(|| format!("https://api.github.com/repos/{owner}/{name}/releases/latest"))
}

/// "v1.2.3" / "1.2" → [1, 2, 3] / [1, 2, 0]. None if it isn't a plain dotted number.
fn parse_version(v: &str) -> Option<[u64; 3]> {
    let v = v.trim().trim_start_matches(['v', 'V']);
    let mut parts = [0u64; 3];
    let mut n = 0;
    for p in v.split('.') {
        if n == 3 {
            return None;
        }
        parts[n] = p.parse().ok()?;
        n += 1;
    }
    (n > 0).then_some(parts)
}

/// True if `candidate` is a higher version than `current`.
pub fn is_newer(candidate: &str, current: &str) -> bool {
    match (parse_version(candidate), parse_version(current)) {
        (Some(a), Some(b)) => a > b,
        _ => false,
    }
}

/// The release, if it is newer than `current_version` and has an APK. `Err` if the JSON is unreadable.
pub fn parse_latest_release(json: &str, current_version: &str) -> Result<Option<Release>, String> {
    let r: Json = serde_json::from_str(json).map_err(|e| e.to_string())?;
    if r.draft || r.prerelease || !is_newer(&r.tag_name, current_version) {
        return Ok(None);
    }
    let Some(apk) = r
        .assets
        .into_iter()
        .find(|a| a.name.to_lowercase().ends_with(".apk"))
    else {
        return Ok(None);
    };
    if !apk.browser_download_url.starts_with("https://github.com/") {
        return Ok(None);
    }
    Ok(Some(Release {
        version: r.tag_name.trim_start_matches(['v', 'V']).to_string(),
        apk_url: apk.browser_download_url,
        apk_size: apk.size,
        notes: r.body.unwrap_or_default(),
        page_url: r.html_url,
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    const JSON: &str = r#"{
        "tag_name": "v0.2.0", "name": "0.2.0", "draft": false, "prerelease": false,
        "html_url": "https://github.com/me/calorie-tracker/releases/tag/v0.2.0",
        "body": "- Recipes\n- Weight",
        "assets": [
            {"name": "notes.txt", "browser_download_url": "https://github.com/x/notes.txt", "size": 5},
            {"name": "calorie-tracker-0.2.0.apk",
             "browser_download_url": "https://github.com/me/calorie-tracker/releases/download/v0.2.0/calorie-tracker-0.2.0.apk",
             "size": 12345678}
        ]
    }"#;

    #[test]
    fn newer_release_with_apk() {
        let r = parse_latest_release(JSON, "0.1.0").unwrap().unwrap();
        assert_eq!(r.version, "0.2.0");
        assert!(r.apk_url.ends_with(".apk"));
        assert_eq!(r.apk_size, 12_345_678);
        assert_eq!(r.notes, "- Recipes\n- Weight");
    }

    #[test]
    fn same_or_older_is_not_offered() {
        assert_eq!(parse_latest_release(JSON, "0.2.0").unwrap(), None);
        assert_eq!(parse_latest_release(JSON, "0.10.0").unwrap(), None);
        assert!(parse_latest_release("{", "0.1.0").is_err());
    }

    #[test]
    fn versions_compare_numerically() {
        assert!(is_newer("v0.10.0", "0.9.9"));
        assert!(is_newer("1.0", "0.9.9"));
        assert!(!is_newer("0.2.0-beta", "0.1.0"));
        assert!(!is_newer("0.1.0", "0.1.0"));
    }

    #[test]
    fn repo_url() {
        assert_eq!(
            latest_release_url("me/calorie-tracker").as_deref(),
            Some("https://api.github.com/repos/me/calorie-tracker/releases/latest")
        );
        assert_eq!(latest_release_url("bad"), None);
        assert_eq!(latest_release_url("a/b?x=1"), None);
    }
}
