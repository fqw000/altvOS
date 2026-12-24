// Copyright 2024 the Parley Authors
// SPDX-License-Identifier: Apache-2.0 OR MIT

use alloc::{
    boxed::Box,
    str::FromStr,
    string::{String, ToString},
    sync::Arc,
    vec,
    vec::Vec,
};
use std::path::Path;

use hashbrown::HashMap;
use roxmltree::{Document, Node};

use super::{
    FallbackKey, FamilyId, FamilyInfo, FamilyNameMap, GenericFamily, GenericFamilyMap, Language,
    Script, scan,
};

// TODO: Use actual generic families here, where available, when fonts.xml is properly parsed.
//       system-ui should map to `variant="compact"` in some scripts during fallback resolution.
const DEFAULT_GENERIC_FAMILIES: &[(GenericFamily, &[&str])] = &[
    (
        GenericFamily::SansSerif,
        &["Roboto Flex", "Roboto", "Noto Sans"],
    ),
    (GenericFamily::Serif, &["Noto Serif"]),
    (GenericFamily::Monospace, &["monospace"]),
    (GenericFamily::Cursive, &["Dancing Script"]),
    (GenericFamily::Fantasy, &["Noto Serif"]),
    (
        GenericFamily::SystemUi,
        &["Roboto Flex", "Roboto", "Noto Sans"],
    ),
    (GenericFamily::Emoji, &["Noto Color Emoji"]),
    (GenericFamily::Math, &["Noto Sans Math", "Noto Sans"]),
];

pub(crate) struct SystemFonts {
    pub(crate) name_map: Arc<FamilyNameMap>,
    pub(crate) generic_families: Arc<GenericFamilyMap>,
    family_map: HashMap<FamilyId, FamilyInfo>,
    locale_fallback: Box<[(Language, FamilyId)]>,
    script_fallback: Box<[(Script, FamilyId)]>,
}

impl SystemFonts {
    pub(crate) fn new() -> Self {
        let android_root: String = std::env::var("ANDROID_ROOT").unwrap_or("/system".to_string());

        let scan::ScannedCollection {
            family_names: mut name_map,
            families: family_map,
            postscript_names,
            file_names,
            ..
        } = scan::ScannedCollection::from_paths(Path::new(&android_root).join("fonts").to_str(), 8);
        let mut generic_families = GenericFamilyMap::default();
        for (family, names) in DEFAULT_GENERIC_FAMILIES {
            generic_families.set(
                *family,
                names
                    .iter()
                    .filter_map(|name| name_map.get(name))
                    .map(|name| name.id()),
            );
        }

        let mut locale_fallback = vec![];
        let mut script_fallback = vec![];

        // Try to get generic info from fonts.xml
        if let Ok(s) = std::fs::read_to_string(Path::new(&android_root).join("etc/fonts.xml")) {
            if let Ok(doc) = Document::parse(s.clone().as_str()) {
                let root = doc.root_element();
                if root.tag_name().name() == "familyset"
                    || root
                        .attribute("version")
                        .is_some_and(|v| usize::from_str(v).is_ok_and(|x| x >= 21))
                {
                    for child in root.children() {
                        match child.tag_name().name() {
                            "alias" => {
                                if let Some((name, to)) =
                                    child.attribute("name").zip(child.attribute("to"))
                                {
                                    if child.attribute("weight").is_some() {
                                        // weight aliases are an Android quirk and are not in­
                                        // teresting for use cases other than Android legacy.
                                        continue;
                                    }
                                    let to_n = name_map.get_or_insert(to);
                                    name_map.add_alias(to_n.id(), name);
                                }
                            }
                            "family" => {
                                // Resolve a <font> node to its scanned family id, by
                                // postScriptName (Android 7+) or by file name (Android 6.0).
                                let resolve_font = |node: &Node<'_, '_>| -> Option<FamilyId> {
                                    if let Some(ps) = node.attribute("postScriptName") {
                                        if let Some(id) = postscript_names.get(ps) {
                                            return Some(*id);
                                        }
                                    }
                                    node.text()
                                        .and_then(|text| file_names.get(text.trim()))
                                        .copied()
                                };

                                let mut add_fallback = |family: FamilyId, langs: &[&str]| {
                                    for lang in langs {
                                        if let Some(scr) = lang.strip_prefix("und-") {
                                            // Undefined lang for script-only fallbacks
                                            script_fallback.push((
                                                scr.parse().unwrap_or(Script::UNKNOWN),
                                                family,
                                            ));
                                        } else if let Ok(locale) = Language::parse(lang) {
                                            if let Some(scr) = locale
                                                .script()
                                                .and_then(|s| s.parse::<Script>().ok())
                                            {
                                                // Also fallback for the script on its own
                                                script_fallback.push((scr, family));
                                                if scr == Script::from_bytes(*b"Hant")
                                                    || scr == Script::from_bytes(*b"Hans")
                                                {
                                                    // Parley detects CJK ideographs as "Hani".
                                                    script_fallback.push((
                                                        Script::from_bytes(*b"Hani"),
                                                        family,
                                                    ));
                                                }
                                            }
                                            locale_fallback.push((locale, family));
                                            // Android 6.0 fonts.xml uses "zh-Hans"/"zh-Hant",
                                            // while parley canonicalizes Chinese fallback keys
                                            // to "zh-CN"/"zh-TW" (see FallbackKey::canonical_locale).
                                            if locale.language() == "zh" {
                                                let canonical = if locale.script() == Some("Hant") {
                                                    "zh-TW"
                                                } else {
                                                    "zh-CN"
                                                };
                                                if let Ok(canonical) = Language::parse(canonical) {
                                                    locale_fallback.push((canonical, family));
                                                }
                                            }
                                        }
                                    }
                                };

                                if let Some(name) = child.attribute("name") {
                                    let f = name_map.get_or_insert(name);
                                    let _id = f.id();
                                    for _child in child.children() {
                                        // TODO: map using postScriptName when available other­
                                        //       wise use the file name, and perhaps if necess­
                                        //       ary (e.g. if it's a collection), do something
                                        //       smarter, or something dumb that meets expecta­
                                        //       tions on Android.
                                    }
                                } else {
                                    let (_has_for, hasnt_for): (
                                        Vec<Node<'_, '_>>,
                                        Vec<Node<'_, '_>>,
                                    ) = child
                                        .children()
                                        .partition(|c| c.attribute("fallbackFor").is_some());

                                    // General fallback families, in fonts.xml priority order.
                                    let fallback_families: Vec<FamilyId> =
                                        hasnt_for.iter().filter_map(resolve_font).collect();

                                    if let Some(langs) = child
                                        .attribute("lang")
                                        .map(|s| s.split(',').collect::<Vec<&str>>())
                                    {
                                        for family in fallback_families {
                                            add_fallback(family, &langs);
                                        }
                                    } else {
                                        // Android 6.0's final unnamed <family> lists
                                        // DroidSansFallback.ttf as the last-resort font for
                                        // CJK ideographs and Common-script CJK punctuation.
                                        for family in fallback_families {
                                            for script in ["Hani", "Zyyy", "Zzzz"] {
                                                if let Ok(script) = script.parse::<Script>() {
                                                    script_fallback.push((script, family));
                                                }
                                            }
                                        }
                                    }
                                }
                                // TODO: interpret variant="compact" without fallbackFor as a
                                //       fallback for system-ui, as falling back to a
                                //       variant="elegant" for system-ui can mess up a layout
                                //       in some scripts.
                            }
                            _ => {}
                        }
                    }
                }
            }
        }

        Self {
            name_map: Arc::new(name_map),
            generic_families: Arc::new(generic_families),
            family_map,
            locale_fallback: locale_fallback.into(),
            script_fallback: script_fallback.into(),
        }
    }

    pub(crate) fn family(&self, id: FamilyId) -> Option<FamilyInfo> {
        self.family_map.get(&id).cloned()
    }

    pub(crate) fn fallback(&self, key: impl Into<FallbackKey>) -> Option<FamilyId> {
        let key: FallbackKey = key.into();
        let script = key.script();

        key.locale()
            .and_then(|locale| {
                self.locale_fallback
                    .iter()
                    .find(|(other, _)| locale == *other)
                    .map(|(_, fid)| *fid)
            })
            .or_else(|| {
                self.script_fallback
                    .iter()
                    .find(|(s, _)| script == *s)
                    .map(|(_, fid)| *fid)
            })
            .or_else(|| {
                self.generic_families
                    .get(GenericFamily::SansSerif)
                    .first()
                    .copied()
            })
    }
}
