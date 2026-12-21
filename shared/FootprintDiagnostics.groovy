/* Shared reporting policy; product adapters retain the platform-facing signatures. */
class FootprintDiagnostics {
    static List<String> readErrorsOf(List<String> diagnostics, List<String> observations) {
        List<String> errors = new ArrayList<String>()
        if (diagnostics == null) {
            return errors
        }
        Iterator<String> entries = diagnostics.iterator()
        while (entries.hasNext()) {
            String entry = entries.next()
            if (observations == null || !observations.contains(entry)) {
                errors.add(entry)
            }
        }
        return errors
    }

    static String resolvePluginName(String descriptorName, String i18nKey,
                                    Closure<?> translate, Closure<?> pluginKey) {
        if (i18nKey != null && !i18nKey.trim().isEmpty() && translate != null) {
            try {
                String translated = translate.call(i18nKey)
                if (translated != null && !translated.trim().isEmpty() && translated != i18nKey) {
                    return translated
                }
            } catch (Exception ignored) {
                // Fall through to the descriptor name.
            }
        }
        if (descriptorName != null && !descriptorName.trim().isEmpty()) {
            return descriptorName
        }
        return pluginKey.call()
    }

    static long nonnegativeLong(String value, long defaultValue) {
        if (value == null) {
            return defaultValue
        }
        long parsed
        try {
            parsed = Long.parseLong(value)
        } catch (NumberFormatException ignored) {
            parsed = -1L
        }
        return parsed < 0L ? defaultValue : parsed
    }
}
