/* =============================================================================
 * Confluence Data Center - App Footprint Analysis
 * ScriptRunner Custom REST Endpoint. Read-only, admin-gated.
 *
 * Version
 *   Declared once as Cfp.VERSION below and printed by every output channel: the
 *   HTML report, the JSON and the generated page. The number lives in exactly
 *   one place, so this header cannot drift away from the code.
 *
 * Purpose
 *   Measures the detectable configuration/content footprint of installed apps
 *   in Confluence Data Center. It inventories extension modules and measures
 *   macro usage in CURRENT and ARCHIVED spaces separately. Native User Macros
 *   are reported as Confluence configuration, not as Marketplace app content.
 *
 * Security
 *   Endpoint is restricted to confluence-administrators.
 *
 * Platform
 *   Confluence 10 / ScriptRunner 10+ (jakarta.ws.rs).
 *
 * Parameters (all optional)
 *   format=html|json|csv        default html
 *   level=app|macro|module      default app (CSV only)
 *   includeSystem=true|false    default false
 *   includeDisabled=true|false  default true
 *   includeArchived=true|false  default false
 *   includeModules=true|false   default false (HTML/JSON detail)
 *   scanUsage=true|false        default true
 *   scanAliases=true|false      default false
 *   scanBudgetMs=<long>         default 120000, 0 = unlimited
 *   appKey=<plugin-key>         optional single-app filter
 *   numbers=de|en               default de
 *   diag=true|false             default false, runs the read-path self-check
 *
 * Confluence page export (POST on the same endpoint URL)
 *   Writes an Executive Summary of the rendered report into a Confluence page.
 *   The administrator picks a space and optionally a parent page; a repeat run
 *   updates the same page instead of creating a second one. The Decision column
 *   of an existing page is read back and carried over verbatim. A failed or
 *   inconclusive read aborts the write - nothing is created and nothing updated.
 *   Everything is done through local Java APIs, no outbound network call.
 *   Rendering the report performs no lookup at all. The export is staged behind
 *   its button: the click opens the space search, choosing a space opens the
 *   parent page search, and only then can the page be generated. Each stage is
 *   one POST on this endpoint, discriminated by an "action" field in the body.
 *   The parent page search matches whole words in the title through the content
 *   index, no longer only the exact title. The field has no button: a title that
 *   was typed and never picked is adopted if such a page already exists and
 *   created by the generating run if it does not; the answer says which of the
 *   two happened. If it cannot be created the run aborts - the report is never
 *   filed at the top level of the space instead, where nobody would look for it.
 *   This endpoint writes into its own instance, so there is no target to pick.
 *
 * Reporting discipline
 *   - A failed read is never rendered as a measured zero.
 *   - A skipped/budgeted usage scan is marked n/m (not measured).
 *   - CURRENT and ARCHIVED macro usage are never mixed.
 *   - The report is read-only and performs no outbound network call.
 * =============================================================================
 */

/* The api.service.content layer, kept and no longer resolved.
 *
 * The space picker of the export used to read its list through
 * com.atlassian.confluence.api.service.content.SpaceService. That concrete type is
 * a Spring AOP proxy, and resolving it inside a ScriptRunner REST endpoint throws
 *   IllegalArgumentException: org.springframework.aop.SpringProxy referenced from
 *   a method is not visible from class loader ... ChainingClassLoader
 * Measured on a customer instance under OP-1063, and measured for the same type on
 * two Confluence 10.2.14 instances under OP-1005 in the sibling space-configuration
 * script. The picker therefore refused on every instance it was opened on. It now
 * reads the SPACES table; see SpaceCatalog and Db below.
 *
 * The imports stay because the finding is about ONE concrete type and its proxy, not
 * about the api.service layer as a whole. That distinction is measured, not assumed:
 * the same sibling script imports and runs api.service.settings.ExtendedPluginSettings
 * and ExtendedPluginSettingsFactory on the same instance line, so api.service.settings
 * is untouched by this. Anyone reinstating an API-layer read here should find what was
 * measured about this one type rather than rediscover it the hard way. */
import com.atlassian.confluence.api.model.Expansion
import com.atlassian.confluence.api.model.content.Space as ApiSpace
import com.atlassian.confluence.api.model.content.SpaceStatus as ApiSpaceStatus
import com.atlassian.confluence.api.model.pagination.PageResponse
import com.atlassian.confluence.api.model.pagination.SimplePageRequest
import com.atlassian.confluence.api.service.content.SpaceService as ApiSpaceService
import com.atlassian.confluence.api.service.content.SpaceService.SpaceFinder
import com.atlassian.confluence.core.BodyContent
import com.atlassian.confluence.core.BodyType
import com.atlassian.confluence.core.DefaultSaveContext
import com.atlassian.confluence.content.service.PageService
import com.atlassian.confluence.content.service.SpaceService
import com.atlassian.confluence.macro.browser.MacroMetadataSource
import com.atlassian.confluence.macro.browser.beans.MacroMetadata
import com.atlassian.confluence.pages.Page
import com.atlassian.confluence.pages.PageManager
import com.atlassian.confluence.renderer.UserMacroConfig
import com.atlassian.confluence.renderer.UserMacroLibrary
import com.atlassian.confluence.search.service.ContentTypeEnum
import com.atlassian.confluence.search.v2.BooleanOperator
import com.atlassian.confluence.search.v2.Index
import com.atlassian.confluence.search.v2.SearchFieldMappings
import com.atlassian.confluence.search.v2.SearchManager
import com.atlassian.confluence.search.v2.SearchQuery
import com.atlassian.confluence.search.v2.query.BooleanQuery
import com.atlassian.confluence.search.v2.query.ContentTypeQuery
import com.atlassian.confluence.search.v2.query.InSpaceQuery
import com.atlassian.confluence.search.v2.query.MacroUsageQuery
import com.atlassian.confluence.search.v2.query.TextFieldQuery
import com.atlassian.confluence.search.v2.query.WildcardTextFieldQuery
import com.atlassian.confluence.setup.settings.GlobalSettingsManager
import com.atlassian.confluence.spaces.Space
import com.atlassian.confluence.spaces.SpaceManager
import com.atlassian.confluence.spaces.SpaceStatus
import com.atlassian.confluence.user.AuthenticatedUserThreadLocal
import com.atlassian.confluence.util.GeneralUtil
import com.atlassian.confluence.util.i18n.I18NBean
import com.atlassian.confluence.util.i18n.I18NBeanFactory

import com.atlassian.plugin.ModuleDescriptor
import com.atlassian.plugin.Plugin
import com.atlassian.plugin.PluginAccessor
import com.atlassian.plugin.PluginInformation
import com.atlassian.plugin.metadata.PluginMetadataManager
import com.atlassian.sal.api.component.ComponentLocator

import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.transform.BaseScript

import org.codehaus.groovy.runtime.InvokerHelper

import jakarta.ws.rs.core.MultivaluedMap
import jakarta.ws.rs.core.Response

import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.function.Consumer
import java.util.regex.Matcher
import java.util.regex.Pattern

@BaseScript CustomEndpointDelegate delegate


/* =============================================================================
 * Constants / utility
 * ========================================================================== */

class Cfp {

    static final String NA = "\u2014"

    /* The single place the report version lives. The file header points here and
     * every output channel prints this constant, so a report always names the
     * build that produced it. */
    static final String VERSION = "4.11"

    static final String MEASURED = "measured"
    static final String DISABLED = "disabled"
    static final String BUDGET = "budget"
    static final String ERROR = "error"
    static final String PARTIAL = "partial"

    /* OP-1066. Where the name of a macro came from. The content index is queried
     * by name, so the set of names decides what can be found at all, and a reader
     * has to be able to tell a name the app declared as a module from one that
     * only the instance-wide catalogue knew about. */
    static final String FROM_DESCRIPTOR = "descriptor"
    static final String FROM_CATALOG = "catalog"

    /* Names the catalogue holds for one app that the descriptor walk did not
     * produce, in catalogue order and without duplicates. Kept free of every
     * Confluence type so the offline suite can hold it to its behaviour: the
     * extraction of names from macro metadata is the part that needs an instance,
     * the decision what to do with them is not. A blank name is dropped rather
     * than scanned, because MacroUsageQuery on an empty string is not a question. */
    static List<String> catalogOnlyNames(Collection<String> catalogNames, Collection<String> alreadyEnumerated) {
        List<String> fresh = new ArrayList<String>()
        if (catalogNames == null) {
            return fresh
        }
        /* One set carries both rejections. A name the descriptor walk already
         * produced and a name this loop has already taken are the same thing to the
         * caller, so seen grows as names are accepted. */
        Set<String> seen = new HashSet<String>()
        if (alreadyEnumerated != null) {
            seen.addAll(alreadyEnumerated)
        }
        for (Iterator<String> nameIterator = catalogNames.iterator(); nameIterator.hasNext(); ) {
            String name = nameIterator.next()
            if (name == null || name.trim().isEmpty()) {
                continue
            }
            if (seen.contains(name)) {
                continue
            }
            seen.add(name)
            fresh.add(name)
        }
        return fresh
    }

    static String html(Object value) {
        if (value == null) {
            return ""
        }
        return value.toString()
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
    }

    static String number(Number value, Locale locale) {
        if (value == null) {
            return NA
        }
        Locale useLocale = locale == null ? Locale.ENGLISH : locale
        return String.format(useLocale, "%,d", value.longValue())
    }

    static String csv(Object value) {
        if (value == null) {
            return "\"\""
        }
        return "\"" + value.toString().replace("\"", "\"\"") + "\""
    }

    static String stringParam(MultivaluedMap queryParams, String name, String defaultValue) {
        Object raw = queryParams == null ? null : queryParams.getFirst(name)
        if (raw == null) {
            return defaultValue
        }
        String value = raw.toString().trim()
        return value.isEmpty() ? defaultValue : value
    }

    static boolean booleanParam(MultivaluedMap queryParams, String name, boolean defaultValue) {
        String value = stringParam(queryParams, name, null)
        if (value == null) {
            return defaultValue
        }
        value = value.toLowerCase(Locale.ROOT)
        if (value in ["true", "1", "yes", "on"]) {
            return true
        }
        if (value in ["false", "0", "no", "off"]) {
            return false
        }
        return defaultValue
    }

    static long longParam(MultivaluedMap queryParams, String name, long defaultValue) {
        String value = stringParam(queryParams, name, null)
        if (value == null) {
            return defaultValue
        }
        try {
            long parsed = Long.parseLong(value)
            return parsed < 0L ? defaultValue : parsed
        } catch (NumberFormatException ignored) {
            return defaultValue
        }
    }

    static String firstValue(Map<String, String[]> document, String fieldName) {
        String[] values = document == null ? null : document.get(fieldName)
        if (values == null || values.length == 0) {
            return null
        }
        return values[0]
    }

    static void note(List<String> sink, String context, Throwable error) {
        if (sink == null) {
            return
        }
        String detail = "unknown error"
        if (error != null) {
            detail = error.getClass().getSimpleName()
            String message = error.getMessage()
            if (message != null && !message.trim().isEmpty()) {
                detail = detail + ": " + message.trim()
            }
        }
        if (detail.length() > 220) {
            detail = detail.substring(0, 220) + "..."
        }
        sink.add(context + " -> " + detail)
    }

    /* A diagnostics list holds two different kinds of entry. A read error is a
     * failure a caught exception produced, and note() above is its only source.
     * An observation is a statement this report makes on purpose: a budget that
     * ran out, a cross-check that disagreed. Both belong in the report, but
     * calling an observation a suppressed read error is a false alarm, so a
     * deliberate entry is recorded in the observation list as well and the two
     * are counted apart. */
    static void observe(List<String> sink, List<String> observations, String text) {
        if (sink == null || text == null) {
            return
        }
        sink.add(text)
        if (observations != null) {
            observations.add(text)
        }
    }

    /* ---- Measurement notes box --------------------------------------------- */

    /* The box carries two kinds of line and they do not mean the same thing.
     * Something that limits or degrades the measurement is a warning. An
     * observation is a statement this report makes on purpose, and its own text
     * says that nothing failed and nothing was suppressed.
     *
     * The colour follows the content. A box whose text says nothing failed must
     * not be painted as though something did: that is the report contradicting
     * itself, and an administrator who learns that yellow can mean nothing stops
     * reading the yellow boxes that mean something.
     *
     * Warning wins when both kinds are present. A real limitation is not made less
     * true by an observation standing next to it.
     *
     * The heading stays "Measurement notes" either way. The box is never split in
     * two and never hidden: the observations are worth reading, they are simply
     * not faults. Both variants keep the base class, so the box geometry and the
     * list rules apply to either colour.
     *
     * The conditions below are the ones that already gate the individual list
     * items, so the colour cannot drift away from the lines it describes. */
    static final String DIAG_INFO = "diag diag-info"
    static final String DIAG_WARN = "diag diag-warn"

    /* Whether the box appears at all. Unchanged in effect, extracted so the
     * visibility rule and the colour rule cannot drift apart. */
    static boolean diagBoxShown(int macrosSkippedByBudget, int diagnostics) {
        return macrosSkippedByBudget > 0 || diagnostics > 0
    }

    /* A macro scan skipped by the budget and a suppressed read error are the two
     * things that degrade this report. Observations are deliberately not an input:
     * no number of them can turn the box into a warning. */
    static String diagClass(int macrosSkippedByBudget, int readErrors) {
        return (macrosSkippedByBudget > 0 || readErrors > 0) ? DIAG_WARN : DIAG_INFO
    }

    /* Everything in a diagnostics list that is not a deliberate observation. */
    static List<String> readErrorsOf(List<String> diagnostics, List<String> observations) {
        List<String> errors = new ArrayList<String>()
        if (diagnostics == null) {
            return errors
        }
        for (Iterator<String> entryIterator = diagnostics.iterator(); entryIterator.hasNext(); ) {
            String entry = entryIterator.next()
            if (observations == null || !observations.contains(entry)) {
                errors.add(entry)
            }
        }
        return errors
    }

    /* The first few names plus the total. A diagnostic that names no names leaves
     * the administrator guessing, and one that names all of them on a large
     * instance prints an inventory instead of a note. */
    static final int MAX_NAMED = 5

    static String nameList(List<String> names) {
        if (names == null || names.isEmpty()) {
            return NA
        }
        int shown = Math.min(MAX_NAMED, names.size())
        String text = String.join(", ", new ArrayList<String>(names.subList(0, shown)))
        if (names.size() > shown) {
            text = text + ", ... (+" + String.valueOf(names.size() - shown) + " more)"
        }
        return text
    }

    static String resolvePluginName(Plugin plugin, I18NBean i18n) {
        String descriptorName = plugin.getName()
        String i18nKey = plugin.getI18nNameKey()
        if (i18nKey != null && !i18nKey.trim().isEmpty() && i18n != null) {
            try {
                String translated = i18n.getText(i18nKey)
                if (translated != null && !translated.trim().isEmpty() && translated != i18nKey) {
                    return translated
                }
            } catch (Exception ignored) {
                // descriptor fallback below
            }
        }
        if (descriptorName != null && !descriptorName.trim().isEmpty()) {
            return descriptorName
        }
        return plugin.getKey()
    }

    static String resolveMacroDisplayName(ModuleDescriptor<?> descriptor, MacroMetadata metadata) {
        String descriptorName = descriptor.getName()
        if (descriptorName != null && !descriptorName.trim().isEmpty()) {
            return descriptorName
        }
        if (metadata != null) {
            String macroName = metadata.getMacroName()
            if (macroName != null && !macroName.trim().isEmpty()) {
                return macroName
            }
        }
        return descriptor.getKey()
    }

    /* Ordered, first match wins. */
    static final List<List<Object>> CATEGORY_RULES = [
        ["Space Blueprints", ["spaceblueprint"]],
        ["Blueprints", ["blueprint"]],
        ["Content Templates", ["contenttemplate"]],
        ["Templates", ["template"]],
        ["Macros", ["macro"]],
        ["Custom Content", ["customcontent", "contenttype"]],
        ["UI", ["webitem", "websection", "webpanel", "webfragment", "webresource", "navigation", "keyboardshortcut"]],
        ["REST / API", ["rest", "resource"]],
        ["HTTP / Servlet", ["servlet", "filter"]],
        ["Search / Index", ["search", "extractor", "index", "query"]],
        ["Editor", ["editor"]],
        ["Events / Listeners", ["listener", "event", "webhook"]],
        ["Jobs / Services", ["job", "scheduler", "service"]],
        ["Permissions / Security", ["permission", "security"]],
        ["Theme / Layout", ["theme", "layout", "decorator"]]
    ]

    static String extensionCategory(String descriptorName) {
        if (descriptorName == null) {
            return "Other"
        }
        String value = descriptorName.toLowerCase(Locale.ROOT)
        for (Iterator<List<Object>> ruleIterator = CATEGORY_RULES.iterator(); ruleIterator.hasNext(); ) {
            List<Object> rule = ruleIterator.next()
            List<String> markers = (List<String>) rule[1]
            for (Iterator<String> markerIterator = markers.iterator(); markerIterator.hasNext(); ) {
                String marker = markerIterator.next()
                if (value.contains(marker)) {
                    return (String) rule[0]
                }
            }
        }
        return "Other"
    }

    static String contentTypeText(Map<String, Integer> values) {
        if (values == null || values.isEmpty()) {
            return NA
        }
        StringBuilder out = new StringBuilder()
        boolean first = true
        for (Iterator<Map.Entry<String, Integer>> entryIterator = values.entrySet().iterator();
             entryIterator.hasNext(); ) {
            Map.Entry<String, Integer> entry = entryIterator.next()
            if (!first) {
                out.append(", ")
            }
            out.append(entry.getKey()).append(": ").append(entry.getValue())
            first = false
        }
        return out.toString()
    }

    static String link(Map<String, Object> base, Map<?, ?> overrides) {
        Map<String, Object> merged = new LinkedHashMap<String, Object>(base)
        if (overrides != null) {
            for (Iterator<Map.Entry<?, ?>> entryIterator = overrides.entrySet().iterator();
                 entryIterator.hasNext(); ) {
                Map.Entry<?, ?> entry = entryIterator.next()
                Object rawKey = entry.getKey()
                if (rawKey != null) {
                    merged.put(rawKey.toString(), entry.getValue())
                }
            }
        }
        StringBuilder out = new StringBuilder("?")
        boolean first = true
        for (Iterator<Map.Entry<String, Object>> entryIterator = merged.entrySet().iterator();
             entryIterator.hasNext(); ) {
            Map.Entry<String, Object> entry = entryIterator.next()
            if (entry.getValue() == null) {
                continue
            }
            if (!first) {
                out.append("&")
            }
            out.append(URLEncoder.encode(entry.getKey(), "UTF-8"))
            out.append("=")
            out.append(URLEncoder.encode(entry.getValue().toString(), "UTF-8"))
            first = false
        }
        return out.toString()
    }
}


/* =============================================================================
 * Impact model
 * ========================================================================== */
