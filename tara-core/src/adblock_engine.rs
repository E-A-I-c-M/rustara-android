//! Ad-blocking wrapper around Brave's `adblock` engine.
//!
//! The engine is built from one or more EasyList-compatible filter lists.
//! Because `adblock::Engine` is built without its `single-thread` feature it
//! is `Send + Sync`; `RwLock` lets the `WebView`'s background IO threads run
//! `should_block_url` concurrently while filter lists are (re)loaded rarely.

use std::sync::RwLock;

use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use adblock::Engine;

use crate::error::TaraError;

struct State {
    engine: Engine,
    /// Raw list texts, kept so the engine can be rebuilt when a list is added.
    lists: Vec<String>,
}

pub struct AdblockEngine {
    state: RwLock<State>,
}

impl AdblockEngine {
    /// An engine with no rules (blocks nothing).
    pub fn new() -> Self {
        Self::from_lists(Vec::new())
    }

    /// Builds an engine from the given filter list texts (EasyList syntax).
    pub fn from_lists(lists: Vec<String>) -> Self {
        let engine = build_engine(&lists);
        Self {
            state: RwLock::new(State { engine, lists }),
        }
    }

    /// Adds a filter list and rebuilds the engine. Returns an error for an
    /// empty/whitespace-only list so callers notice missing bundled assets.
    pub fn add_filter_list(&self, list_text: &str) -> Result<(), TaraError> {
        if list_text.trim().is_empty() {
            return Err(TaraError::InvalidInput(
                "filter list text must not be empty".into(),
            ));
        }
        let mut state = self
            .state
            .write()
            .map_err(|_| TaraError::Internal("adblock lock poisoned".into()))?;
        let mut lists = state.lists.clone();
        lists.push(list_text.to_string());
        state.engine = build_engine(&lists);
        state.lists = lists;
        Ok(())
    }

    /// Drops all filter lists.
    pub fn clear(&self) -> Result<(), TaraError> {
        let mut state = self
            .state
            .write()
            .map_err(|_| TaraError::Internal("adblock lock poisoned".into()))?;
        state.lists.clear();
        state.engine = build_engine(&state.lists);
        Ok(())
    }

    /// Number of filter lists currently loaded.
    pub fn list_count(&self) -> u32 {
        match self.state.read() {
            Ok(state) => state.lists.len() as u32,
            Err(_) => 0,
        }
    }

    /// Returns `true` when the request for `url` (of `resource_type`) from
    /// `source_url` matches a blocking rule and no exception rule.
    ///
    /// Never fails: malformed URLs are not blocked, since a parse failure
    /// must not break page loads.
    pub fn should_block_url(&self, url: &str, source_url: &str, resource_type: &str) -> bool {
        let request_type = normalize_request_type(resource_type);
        // A bad/unsupported source URL (about:blank, data:, malformed) falls
        // back to an empty source so the request is still evaluated.
        let request = Request::new(url, source_url, request_type, "GET")
            .or_else(|_| Request::new(url, "", request_type, "GET"));
        let Ok(request) = request else {
            return false;
        };
        match self.state.read() {
            Ok(state) => state.engine.check_network_request(&request).should_block(),
            Err(_) => false,
        }
    }
}

impl Default for AdblockEngine {
    fn default() -> Self {
        Self::new()
    }
}

fn build_engine(lists: &[String]) -> Engine {
    let mut set = FilterSet::new(false);
    for list in lists {
        set.add_filter_list(list.clone(), ParseOptions::default());
    }
    Engine::new_with_filter_set(set)
}

/// Maps common WebView / browser resource type names onto the identifiers
/// `adblock::request::Request` understands.
fn normalize_request_type(resource_type: &str) -> &'static str {
    match resource_type.trim().to_ascii_lowercase().as_str() {
        "beacon" | "ping" => "ping",
        "csp_report" => "csp_report",
        "document" | "main_frame" | "mainframe" => "document",
        "font" => "font",
        "image" | "imageset" | "img" => "image",
        "media" | "video" | "audio" => "media",
        "object" | "object_subrequest" => "object",
        "popup" => "popup",
        "script" | "js" => "script",
        "stylesheet" | "css" | "style" => "stylesheet",
        "sub_frame" | "subframe" | "subdocument" | "iframe" => "sub_frame",
        "websocket" | "ws" => "websocket",
        "xhr" | "xmlhttprequest" | "fetch" => "xhr",
        _ => "other",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const LISTS: &str = r#"
! Title: Tara test list
||ads.example.com^
||tracker.example.net/pixel.js$script,third-party
||cdn.example.org/banner/*$image
||example.com^$script
@@||example.com/ads.js$script
##.ad-banner
"#;

    fn engine() -> AdblockEngine {
        AdblockEngine::from_lists(vec![LISTS.to_string()])
    }

    #[test]
    fn empty_engine_blocks_nothing() {
        let engine = AdblockEngine::new();
        assert!(!engine.should_block_url("https://ads.example.com/a.js", "https://news.test/", "script"));
        assert_eq!(engine.list_count(), 0);
    }

    #[test]
    fn blocks_matching_host_and_subdomains() {
        let engine = engine();
        assert!(engine.should_block_url("https://ads.example.com/banner.png", "https://news.test/", "image"));
        assert!(engine.should_block_url("http://sub.ads.example.com/x", "https://news.test/", "other"));
        // Not the blocked host.
        assert!(!engine.should_block_url("https://news.example.com/story", "https://news.test/", "document"));
    }

    #[test]
    fn third_party_script_rule_checks_source() {
        let engine = engine();
        let third_party =
            engine.should_block_url("https://tracker.example.net/pixel.js", "https://news.test/", "script");
        assert!(third_party);
        // Same-site (first-party) request is not matched by `$third-party`.
        let first_party =
            engine.should_block_url("https://tracker.example.net/pixel.js", "https://www.tracker.example.net/", "script");
        assert!(!first_party);
        // Wrong resource type.
        let as_image =
            engine.should_block_url("https://tracker.example.net/pixel.js", "https://news.test/", "image");
        assert!(!as_image);
    }

    #[test]
    fn resource_type_rule_applies_only_to_that_type() {
        let engine = engine();
        assert!(engine.should_block_url("https://cdn.example.org/banner/summer.png", "https://news.test/", "image"));
        assert!(!engine.should_block_url("https://cdn.example.org/banner/summer.png", "https://news.test/", "script"));
        // Resource type names are normalized.
        assert!(engine.should_block_url("https://cdn.example.org/banner/summer.png", "https://news.test/", "IMG"));
    }

    #[test]
    fn exception_rule_allows_request() {
        let engine = engine();
        // `||example.com^$script` would block this, but the `@@` rule allows it.
        assert!(!engine.should_block_url("https://example.com/ads.js", "https://news.test/", "script"));
        // The exception only covers the exact /ads.js path.
        assert!(engine.should_block_url("https://example.com/other.js", "https://news.test/", "script"));
        // And the blocking rule is script-only.
        assert!(!engine.should_block_url("https://example.com/page", "https://news.test/", "document"));
    }

    #[test]
    fn malformed_urls_and_sources_are_not_blocked() {
        let engine = engine();
        assert!(!engine.should_block_url("not a url", "https://news.test/", "document"));
        assert!(!engine.should_block_url("", "https://news.test/", "document"));
        // Invalid source URL falls back to an empty source and still evaluates.
        assert!(engine.should_block_url("https://ads.example.com/x.js", "about:blank", "script"));
        // Third-party rule still matches when the source could not be parsed.
        assert!(engine.should_block_url("https://tracker.example.net/pixel.js", "::bad::", "script"));
    }

    #[test]
    fn add_filter_list_rebuilds_and_clear_drops_rules() {
        let engine = AdblockEngine::new();
        assert!(!engine.should_block_url("https://ads.example.com/x", "https://news.test/", "script"));

        engine.add_filter_list("||ads.example.com^").unwrap();
        assert_eq!(engine.list_count(), 1);
        assert!(engine.should_block_url("https://ads.example.com/x", "https://news.test/", "script"));

        engine.add_filter_list("||more-ads.test^").unwrap();
        assert_eq!(engine.list_count(), 2);
        assert!(engine.should_block_url("https://ads.example.com/x", "https://news.test/", "script"));
        assert!(engine.should_block_url("https://more-ads.test/x", "https://news.test/", "script"));
        assert!(!engine.should_block_url("https://news.test/x", "https://news.test/", "document"));

        engine.clear().unwrap();
        assert_eq!(engine.list_count(), 0);
        assert!(!engine.should_block_url("https://ads.example.com/x", "https://news.test/", "script"));
    }

    #[test]
    fn empty_filter_list_is_rejected() {
        let engine = AdblockEngine::new();
        assert!(matches!(engine.add_filter_list("   \n"), Err(TaraError::InvalidInput(_))));
        assert_eq!(engine.list_count(), 0);
    }
}
