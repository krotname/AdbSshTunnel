package name.krot.adbsshtunnel;

import java.util.Locale;

enum LanguageOption {
    SYSTEM("", "🌐"), RU("ru", "🇷🇺"), EN("en", "🇬🇧"),
    ZH("zh-Hans", "🇨🇳"), ES("es", "🇪🇸"), DE("de", "🇩🇪");

    final String tag;
    final String flag;

    LanguageOption(String tag, String flag) {
        this.tag = tag;
        this.flag = flag;
    }

    static LanguageOption current(String tags) {
        if (tags.isEmpty()) return SYSTEM;
        String primary = Locale.forLanguageTag(tags.split(",", 2)[0]).getLanguage();
        for (LanguageOption option : values()) {
            if (option.tag.equals(primary) || option.tag.startsWith(primary + "-")) return option;
        }
        return SYSTEM;
    }
}
