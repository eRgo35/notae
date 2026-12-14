//! The language choice and its Android tags.

use notae_app_core::ui::UiModel;
use notae_app_core::ui_prefs::LanguageChoice;

#[test]
fn android_locale_tags_map_to_choices() {
    assert_eq!(LanguageChoice::from_tag(""), LanguageChoice::System);
    assert_eq!(LanguageChoice::from_tag("en"), LanguageChoice::English);
    assert_eq!(LanguageChoice::from_tag("en-US"), LanguageChoice::English);
    assert_eq!(LanguageChoice::from_tag("pl-PL"), LanguageChoice::Polish);
    assert_eq!(LanguageChoice::from_tag("fr"), LanguageChoice::System);
    for choice in [
        LanguageChoice::System,
        LanguageChoice::English,
        LanguageChoice::Polish,
    ] {
        assert_eq!(LanguageChoice::from_tag(choice.tag()), choice);
    }
}

#[test]
fn settings_indices_round_trip() {
    for choice in [
        LanguageChoice::System,
        LanguageChoice::English,
        LanguageChoice::Polish,
    ] {
        assert_eq!(LanguageChoice::from_index(choice.index()), choice);
    }
    assert_eq!(LanguageChoice::from_index(7), LanguageChoice::System);
}

#[test]
fn set_language_chosen_stamps_settings_modified() {
    let start = notae_app_core::clock::unix_now_ms();
    let mut model = UiModel::new();
    model.set_language("pl-PL", true).expect("no file to save");
    assert_eq!(model.ui_prefs().language, "pl");
    assert!(model.ui_prefs().settings_modified >= start);
}

#[test]
fn set_language_unchosen_does_not_stamp() {
    let mut model = UiModel::new();
    model.set_language("en", false).expect("no file to save");
    assert_eq!(model.ui_prefs().language, "en");
    assert_eq!(model.ui_prefs().settings_modified, 0);
    model.set_language("fr", false).expect("no file to save");
    assert_eq!(
        model.ui_prefs().language,
        "",
        "an unsupported tag follows the system"
    );
    assert_eq!(model.ui_prefs().settings_modified, 0);
}
