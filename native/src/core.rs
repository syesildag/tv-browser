//! The blocker without any JNI, so that it can be tested on the Mac.

use std::collections::HashSet;
use std::path::Path;
use std::sync::{Arc, RwLock};

use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use adblock::Engine;

static ENGINE: RwLock<Option<Arc<Engine>>> = RwLock::new(None);

fn current() -> Option<Arc<Engine>> {
    ENGINE.read().ok()?.clone()
}

/// Reads filter lists and writes the compiled engine to `out`. Returns the number of lines read.
///
/// The file is written next to `out` first and renamed, so `out` is never half written.
pub fn compile<P: AsRef<Path>>(lists: &[P], out: &Path) -> Result<usize, String> {
    let mut set = FilterSet::new(false);
    let mut lines = 0;
    for path in lists {
        let text = std::fs::read_to_string(path).map_err(|e| e.to_string())?;
        lines += text.lines().count();
        set.add_filter_list(text, ParseOptions::default());
    }
    let data = Engine::new_with_filter_set(set).serialize();
    let part = out.with_extension("part");
    std::fs::write(&part, data).map_err(|e| e.to_string())?;
    std::fs::rename(&part, out).map_err(|e| e.to_string())?;
    Ok(lines)
}

fn read(path: &Path) -> Result<Engine, String> {
    let data = std::fs::read(path).map_err(|e| e.to_string())?;
    let mut engine = Engine::default();
    engine.deserialize(&data).map_err(|e| format!("{e:?}"))?;
    Ok(engine)
}

fn blocks(engine: &Engine, url: &str, source: &str, kind: &str) -> bool {
    match Request::new(url, source, kind, "get") {
        Ok(request) => engine.check_network_request(&request).should_block(),
        Err(_) => false,
    }
}

/// Loads a compiled engine and starts using it, but only if it still behaves sensibly:
/// a well-known ad server must be blocked, a usual advert name hidden, and ordinary pages left alone.
///
/// The name matters: the engine's lookup of names depends on the processor (32 or 64 bit), so a
/// file prepared on another kind of machine blocks requests but silently hides almost nothing.
pub fn load(path: &Path) -> Result<(), String> {
    let engine = read(path)?;
    let page = "https://www.example.com/";
    if !blocks(&engine, "https://securepubads.g.doubleclick.net/tag/js/gpt.js", page, "script") {
        return Err("a known ad was not blocked".into());
    }
    for url in ["https://www.example.com/app.js", "https://www.arte.tv/", "https://www.france.tv/"] {
        if blocks(&engine, url, url, "script") {
            return Err(format!("{url} was blocked"));
        }
    }
    let names = ["ad-banner-container", "ad-banner", "adsbygoogle-box", "ad-container"];
    if engine.hidden_class_id_selectors(names, [""], &HashSet::new()).is_empty() {
        return Err("usual advert names were not hidden".into());
    }
    *ENGINE.write().map_err(|e| e.to_string())? = Some(Arc::new(engine));
    Ok(())
}

pub fn check(url: &str, source: &str, kind: &str) -> bool {
    current().is_some_and(|engine| blocks(&engine, url, source, kind))
}

/// What to hide on this page, as JSON: `{"hide":[…],"exceptions":[…],"generic":true}`.
/// `generic` says whether `generic()` should be asked about the page's classes and ids.
pub fn cosmetics(url: &str) -> String {
    let Some(engine) = current() else {
        return r#"{"hide":[],"exceptions":[],"generic":false}"#.into();
    };
    let found = engine.url_cosmetic_resources(url);
    serde_json::json!({
        "hide": found.hide_selectors,
        "exceptions": found.exceptions,
        "generic": !found.generichide,
    })
    .to_string()
}

/// Selectors to hide for the classes and ids seen on a page, as a JSON list.
/// The arguments hold one name per line.
pub fn generic(classes: &str, ids: &str, exceptions: &str) -> String {
    let names = |text: &str| -> Vec<String> {
        text.split('\n').filter(|n| !n.is_empty()).map(str::to_owned).collect()
    };
    let Some(engine) = current() else { return "[]".into() };
    let exceptions: HashSet<String> = names(exceptions).into_iter().collect();
    let found = engine.hidden_class_id_selectors(names(classes), names(ids), &exceptions);
    serde_json::json!(found).to_string()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;

    fn folder(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("salon-{}-{name}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    // One test, because the loaded engine is shared by the whole process.
    #[test]
    fn compiles_loads_and_blocks() {
        let dir = folder("main");
        let list = dir.join("list.txt");
        std::fs::write(
            &list,
            "[Adblock Plus 2.0]\n||doubleclick.net^\n||ads.test^$script\n||jump.test^$popup\n@@||ads.test/allowed.js\n\
             ##.pub-banner\n##.ad-banner\nsite.test##.site-ad\nsite.test#@#.pub-banner\n",
        )
        .unwrap();
        let out = dir.join("engine.dat");
        assert_eq!(compile(&[&list], &out), Ok(9));
        assert!(!dir.join("engine.part").exists());
        assert!(!check("https://doubleclick.net/a.js", "https://a.test/", "script"));

        load(&out).unwrap();
        assert!(check("https://ads.test/x.js", "https://a.test/", "script"));
        assert!(!check("https://ads.test/x.png", "https://a.test/", "image"));
        assert!(!check("https://ads.test/allowed.js", "https://a.test/", "script"));
        assert!(!check("https://a.test/app.js", "https://a.test/", "script"));
        assert!(check("https://jump.test/x", "https://a.test/", "popup"));
        assert!(!check("https://jump.test/x", "https://a.test/", "subdocument"));
        assert!(!check("not an address", "", "script"));

        let site: serde_json::Value = serde_json::from_str(&cosmetics("https://site.test/p")).unwrap();
        assert_eq!(site["hide"], serde_json::json!([".site-ad"]));
        assert_eq!(site["exceptions"], serde_json::json!([".pub-banner"]));
        assert_eq!(generic("pub-banner\nother", "", ""), r#"[".pub-banner"]"#);
        assert_eq!(generic("pub-banner", "", ".pub-banner"), "[]");

        // A damaged file is refused and the working engine stays.
        let mut data = std::fs::read(&out).unwrap();
        let middle = data.len() / 2;
        data[middle] ^= 0xff;
        let damaged = dir.join("damaged.dat");
        std::fs::write(&damaged, &data).unwrap();
        assert!(load(&damaged).is_err());
        std::fs::write(&damaged, &data[..10]).unwrap();
        assert!(load(&damaged).is_err());

        // A list that blocks nothing useful, or an ordinary site, is refused too.
        for bad in ["! empty\n", "||doubleclick.net^\n", "||doubleclick.net^\n||arte.tv^\n##.ad-banner\n"] {
            std::fs::write(&list, bad).unwrap();
            compile(&[&list], &damaged).unwrap();
            assert!(load(&damaged).is_err());
        }
        assert!(check("https://ads.test/x.js", "https://a.test/", "script"));
        assert!(compile(&[dir.join("missing.txt")], &out).is_err());
        std::fs::remove_dir_all(dir).unwrap();
    }
}
