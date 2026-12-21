/* =============================================================================
 * Jira Data Center - App Footprint Analysis
 * ScriptRunner Custom REST Endpoint. Admin-gated. The measurement is read-only;
 * the only write is the opt-in Confluence page export described below.
 *
 * Version
 *   Declared once as Fp.VERSION below and printed by every output channel: the
 *   HTML report, the JSON and the generated Confluence page. The number lives in
 *   exactly one place, so this header cannot drift away from the code.
 *
 * Purpose
 *   Measures how much detectable configuration and data footprint every
 *   installed app leaves behind in this Jira instance. Built as an audit
 *   instrument for customer instances: the measurement itself never writes and
 *   produces a self-contained artifact (HTML / JSON / CSV).
 *
 * Confluence page export (POST on the same endpoint URL)
 *   The HTML report can write its executive summary into a Confluence page and
 *   updates that same page on every later run. Confluence is a foreign instance
 *   from inside a Jira JVM, so the application links, the space list, the page
 *   search, the existence check and the write all travel through a Jira
 *   application link. Those are the only outbound calls in this file and they are
 *   deliberate: there is no local Confluence type to talk to. A missing link is
 *   reported as a missing link, never as an empty space list.
 *   Rendering the report performs no lookup at all. The export is staged behind
 *   its button: the click lists the Confluence application links, choosing a
 *   target loads that target's spaces, choosing a space opens the parent page
 *   search, and only then can the page be generated. Every stage is one POST on
 *   this endpoint, discriminated by an "action" field in the body.
 *   The parent page field has no button. A title that was typed and never picked
 *   is adopted if such a page already exists and created by the generating run if
 *   it does not; the answer says which of the two happened. If it cannot be
 *   created the run aborts - the report is never filed at the top level of the
 *   space instead, where nobody would look for it.
 *   The Decision column of the generated page belongs to the administrator. It
 *   is read back from the existing page and carried over verbatim, and if that
 *   read fails for any reason nothing is written at all - see DecisionRead.
 *
 * Platform
 *   javax / jakarta neutral. The JAX-RS Response class is resolved at runtime and
 *   the closure parameter is untyped, so no jakarta.* or javax.* import is present.
 *   The namespace a ScriptRunner script needs follows the SCRIPTRUNNER version,
 *   not the Jira version: ScriptRunner 10.x and above use jakarta.ws.rs.*, 8.x to
 *   9.x use javax.ws.rs.*. This file runs on either line without being edited.
 *
 * Parameters (all optional)
 *   format=html|json|csv      default html
 *   includeSystem=true|false  default false  system-provided apps
 *   includeDisabled=true|false default true  installed but disabled apps
 *   includeDrafts=true|false  default false  draft workflows in the scan
 *   includeModules=true|false default false  full module list per app
 *   includeArchived=true|false default false separate archived Project and
 *                                            Issue evidence from current impact
 *   includeReach=true|false   default true   trace references through workflow
 *                                            schemes and screen schemes to the
 *                                            Projects that actually use them
 *   issueCounts=true|false    default true   count Issues per app custom
 *                                            field and per reached Project
 *   issueBudgetMs=<long>      default 120000 time budget for the expensive
 *                                            phases: Issue counting AND the
 *                                            screen scheme index behind
 *                                            includeReach. 0 = unlimited.
 *                                            Anything beyond the budget is
 *                                            reported as NOT MEASURED, never
 *                                            as zero.
 *   numbers=de|en             default de     thousands separator style
 *
 * Reporting discipline
 *   A failed read is never rendered as a measured zero. Every suppressed error
 *   is recorded per field and per app and is surfaced in the report.
 * ========================================================================== */

import com.atlassian.applinks.api.ApplicationLink
import com.atlassian.applinks.api.ApplicationLinkRequestFactory
import com.atlassian.applinks.api.ApplicationLinkService
import com.atlassian.applinks.api.ApplicationType
import com.atlassian.applinks.api.CredentialsRequiredException

import com.atlassian.jira.component.ComponentAccessor
import com.atlassian.jira.config.properties.ApplicationProperties
import com.atlassian.jira.issue.CustomFieldManager
import com.atlassian.jira.issue.Issue
import com.atlassian.jira.issue.IssueManager
import com.atlassian.jira.issue.fields.CustomField
import com.atlassian.jira.issue.fields.screen.FieldScreen
import com.atlassian.jira.issue.fields.screen.FieldScreenManager
import com.atlassian.jira.issue.fields.screen.FieldScreenScheme
import com.atlassian.jira.issue.fields.screen.FieldScreenSchemeItem
import com.atlassian.jira.issue.fields.screen.FieldScreenSchemeManager
import com.atlassian.jira.issue.fields.screen.FieldScreenTab
import com.atlassian.jira.issue.fields.screen.issuetype.IssueTypeScreenScheme
import com.atlassian.jira.issue.fields.screen.issuetype.IssueTypeScreenSchemeManager
import com.atlassian.jira.issue.issuetype.IssueType
import com.atlassian.jira.project.Project
import com.atlassian.jira.project.ProjectManager
import com.atlassian.jira.scheme.Scheme
import com.atlassian.jira.security.JiraAuthenticationContext
import com.atlassian.jira.util.BuildUtilsInfo
import com.atlassian.jira.util.I18nHelper
import com.atlassian.jira.workflow.JiraWorkflow
import com.atlassian.jira.workflow.WorkflowManager
import com.atlassian.jira.workflow.WorkflowSchemeManager

import com.atlassian.plugin.ModuleDescriptor
import com.atlassian.plugin.Plugin
import com.atlassian.plugin.PluginAccessor
import com.atlassian.plugin.PluginInformation
import com.atlassian.plugin.metadata.PluginMetadataManager

import com.atlassian.sal.api.component.ComponentLocator
import com.atlassian.sal.api.net.Request

import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate

import org.ofbiz.core.entity.GenericValue

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.transform.BaseScript

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@BaseScript CustomEndpointDelegate delegate

/* =============================================================================
 * Utility - deliberately free of any Jira type so it stays unit-testable
 * ========================================================================== */

class Fp {

    static final String NA = "\u2014"

    /* The single place the report version lives. The file header points here and
     * every output channel prints this constant, so a report always names the
     * build that produced it. */
    static final String VERSION = "3.12"

    /* A needle can only occur inside a single token, so shorter tokens are
     * dropped. Needles below this length fall back to a raw scan. */
    static final int MIN_TOKEN = 4
    static final int ARCHIVED_ISSUE_BATCH_SIZE = 200

    static final String MEASURED = "measured"
    static final String DISABLED = "disabled"
    static final String BUDGET = "budget"
    static final String ERROR = "error"
    static final String SKIPPED = "skipped"
    static final String NOT_EVALUATED = "notEvaluated"
    static final String PARTIAL = "partial"

    static boolean hasValue(Object value) {
        if (value == null) {
            return false
        }
        if (value instanceof CharSequence) {
            return value.toString().length() > 0
        }
        if (value instanceof Collection) {
            return !((Collection<?>) value).isEmpty()
        }
        if (value instanceof Map) {
            return !((Map<?, ?>) value).isEmpty()
        }
        if (value.getClass().isArray()) {
            return java.lang.reflect.Array.getLength(value) > 0
        }
        return true
    }

    static Object measuredValue(String state, Object value) {
        return MEASURED.equals(state) ? value : null
    }

    static String csvMeasurement(String state, Number value) {
        Object measured = measuredValue(state, value)
        return measured == null ? "" : measured.toString()
    }

    static String partitionDisplayState(String reachState, boolean inventoryComplete) {
        if (reachState != MEASURED) {
            return reachState
        }
        return inventoryComplete ? MEASURED : ERROR
    }

    static String countDisplayState(boolean enabled, String sourceState, Number value) {
        if (!enabled) {
            return DISABLED
        }
        if (sourceState != MEASURED) {
            return sourceState
        }
        return value == null ? ERROR : MEASURED
    }

    /*
     * OP-1463. "Issues All" is CustomField.getIssuesWithValue(): "Returns number of
     * issues containing at least one non empty value for the custom field" (Javadoc
     * 10.3.0). Per "Analyzing the usage of custom fields" (Jira DC 10.3) that count
     * "includes both issues with default values and archived issues" and "is
     * refreshed once a day". Active = All - Archived is therefore a valid
     * subtraction, but All is a daily snapshot while Archived is counted live, so
     * Active can drift by the changes since the last refresh; a negative result is
     * reported as err. Whether the live archived scan (Fp.hasValue) also counts
     * default values the way Jira does is UNKNOWN.
     */
    static final String ISSUES_ALL_TITLE = "Jira's custom field usage count, refreshed once a day. " +
        "Includes archived Issues and Issues with default values."
    static final String ISSUES_ACTIVE_TITLE = "Issues With Value \u00B7 Active. " +
        "Active = All (daily snapshot) minus Archived (live count), so it can drift by the changes since the last daily refresh."

    /* The Active/Archived pair exists only when the archive scan ran. Without it the
     * pair would read "off" next to a measured total, so it is not shown at all. */
    static boolean showIssueSplit(boolean includeArchived) {
        return includeArchived
    }

    static int fieldTableColumns(boolean includeArchived) {
        return showIssueSplit(includeArchived) ? 11 : 9
    }

    static String issueTotalCell(String state, Number value, Locale locale) {
        if (state == MEASURED && value != null) {
            return html(number(value, locale))
        }
        if (state == DISABLED) {
            return "<span class=\"muted\" title=\"Issue counts disabled\">off</span>"
        }
        if (state == NOT_EVALUATED) {
            return "<span class=\"muted\">n/e</span>"
        }
        if (state == BUDGET) {
            return "<span class=\"warn\" title=\"Time budget exhausted before the Issue count\">n/m</span>"
        }
        return "<span class=\"bad\" title=\"Issue count failed, see diagnostics\">err</span>"
    }

    /*
     * Descriptor markers whose modules expose an HTTP surface. Counted separately
     * from the category heuristic because an audit asks a different question here:
     * not "what kind of app is this" but "what does it hang into the web layer".
     */
    static final List<String> REST_MARKERS = ["rest"]
    static final List<String> SERVLET_MARKERS = ["servlet", "downloadable"]

    /* ---- escaping and formatting --------------------------------------- */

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

    static String number(Number value, Locale loc) {
        if (value == null) {
            return NA
        }
        return String.format(loc == null ? Locale.ENGLISH : loc, "%,d", value.longValue())
    }

    static String csv(Object value) {
        if (value == null) {
            return "\"\""
        }
        return "\"" + value.toString().replace("\"", "\"\"") + "\""
    }

    /* ---- query parameters ---------------------------------------------- */

    static String stringParam(Object queryParams, String name, String defaultValue) {
        Object raw = queryParams == null ? null : queryParams.getFirst(name)
        if (raw == null) {
            return defaultValue
        }
        String value = raw.toString().trim()
        return value.isEmpty() ? defaultValue : value
    }

    static boolean booleanParam(Object queryParams, String name, boolean defaultValue) {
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

    static long longParam(Object queryParams, String name, long defaultValue) {
        String value = stringParam(queryParams, name, null)
        if (value == null) {
            return defaultValue
        }
        try {
            long parsed = Long.parseLong(value)
            return parsed < 0 ? defaultValue : parsed
        } catch (NumberFormatException ignored) {
            return defaultValue
        }
    }

    static String link(Map<String, Object> base, Map<String, Object> overrides) {
        Map<String, Object> merged = new LinkedHashMap<String, Object>(base)
        if (overrides != null) {
            merged.putAll(overrides)
        }
        StringBuilder out = new StringBuilder("?")
        boolean first = true
        for (Iterator<Map.Entry<String, Object>> entryIterator = merged.entrySet().iterator();
             entryIterator.hasNext(); ) {
            Map.Entry<String, Object> entry = entryIterator.next()
            if (entry.value == null) {
                continue
            }
            if (!first) {
                out.append("&")
            }
            out.append(URLEncoder.encode(entry.key, "UTF-8"))
            out.append("=")
            out.append(URLEncoder.encode(entry.value.toString(), "UTF-8"))
            first = false
        }
        return out.toString()
    }

    /* ---- diagnostics ---------------------------------------------------- */

    static void note(List<String> sink, String context, Throwable error) {
        if (sink == null) {
            return
        }
        sink.add(context + " -> " + errorDetail(error))
    }

    static String errorDetail(Throwable error) {
        String detail = "unknown error"
        if (error != null) {
            detail = error.getClass().getSimpleName()
            String message = error.getMessage()
            if (message != null && !message.trim().isEmpty()) {
                detail = detail + ": " + message.trim()
            }
        }
        return detail.length() > 200 ? detail.substring(0, 200) + "..." : detail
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
    static boolean diagBoxShown(int unresolvedTypeFields, int diagnostics,
                                int issueCountsSkippedByBudget, boolean screenReachTruncated) {
        return unresolvedTypeFields > 0 || diagnostics > 0 || issueCountsSkippedByBudget > 0 ||
            screenReachTruncated
    }

    /* An unresolved type field, an issue count skipped by the budget, a truncated
     * screen reach and a suppressed read error are the four things that degrade
     * this report. Observations are deliberately not an input: no number of them
     * can turn the box into a warning. */
    static String diagClass(int unresolvedTypeFields, int issueCountsSkippedByBudget,
                            boolean screenReachTruncated, int readErrors) {
        return (unresolvedTypeFields > 0 || issueCountsSkippedByBudget > 0 || screenReachTruncated ||
            readErrors > 0) ? DIAG_WARN : DIAG_INFO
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

    /* ---- substring counting --------------------------------------------- */

    /** Non-overlapping, left to right. Reference implementation. */
    static int occurrences(String text, String search) {
        if (text == null || search == null || search.isEmpty()) {
            return 0
        }
        int count = 0
        int offset = 0
        while (true) {
            int position = text.indexOf(search, offset)
            if (position < 0) {
                break
            }
            count++
            offset = position + search.length()
        }
        return count
    }

    static boolean tokenChar(char c) {
        return Character.isLetterOrDigit(c) ||
            c == ('.' as char) || c == ('_' as char) ||
            c == ('-' as char) || c == ('$' as char)
    }

    /** True when every character of the needle is a token character. */
    static boolean tokenSafe(String needle) {
        if (needle == null || needle.isEmpty()) {
            return false
        }
        for (int i = 0; i < needle.length(); i++) {
            if (!tokenChar(needle.charAt(i))) {
                return false
            }
        }
        return true
    }

    /**
     * Distinct maximal token runs of the text with their multiplicity.
     * A token-safe needle can never span a token boundary, so counting inside
     * the tokens is exactly equivalent to scanning the whole text.
     */
    static Map<String, Integer> tokenize(String text) {
        Map<String, Integer> counts = new HashMap<String, Integer>()
        if (text == null || text.isEmpty()) {
            return counts
        }
        int length = text.length()
        int start = -1
        for (int i = 0; i <= length; i++) {
            boolean inToken = i < length && tokenChar(text.charAt(i))
            if (inToken) {
                if (start < 0) {
                    start = i
                }
            } else if (start >= 0) {
                if (i - start >= MIN_TOKEN) {
                    String token = text.substring(start, i)
                    Integer seen = counts.get(token)
                    counts.put(token, seen == null ? 1 : seen + 1)
                }
                start = -1
            }
        }
        return counts
    }

    /** Distinct tokens joined by a non-token character, used as a fast reject. */
    static String blob(Map<String, Integer> tokens) {
        if (tokens == null || tokens.isEmpty()) {
            return ""
        }
        return "\n" + String.join("\n", tokens.keySet()) + "\n"
    }

    /**
     * Cheap reject. False means the needle provably does not occur anywhere in
     * the text the blob was built from. True means it might, so the exact count
     * still has to run. A needle that cannot use the token index always says
     * true, so correctness never depends on this.
     */
    static boolean mayOccur(String blob, String needle) {
        if (needle == null || needle.isEmpty()) {
            return false
        }
        if (needle.length() < MIN_TOKEN || !tokenSafe(needle)) {
            return true
        }
        return blob != null && blob.indexOf(needle) >= 0
    }

    /** Union of the distinct tokens of many token maps. */
    static Map<String, Integer> mergeTokens(List<Map<String, Integer>> maps) {
        Map<String, Integer> merged = new HashMap<String, Integer>()
        for (Iterator<Map<String, Integer>> sourceIterator = maps.iterator(); sourceIterator.hasNext(); ) {
            Map<String, Integer> source = sourceIterator.next()
            for (Iterator<Map.Entry<String, Integer>> entryIterator = source.entrySet().iterator();
                 entryIterator.hasNext(); ) {
                Map.Entry<String, Integer> entry = entryIterator.next()
                Integer seen = merged.get(entry.key)
                merged.put(entry.key, seen == null ? entry.value : seen + entry.value)
            }
        }
        return merged
    }

    /**
     * Exactly equal to occurrences(text, needle), but pays the cost of the
     * distinct token set per needle instead of the cost of the full text.
     */
    static int countIn(Map<String, Integer> tokens, String blob, String text, String needle) {
        if (needle == null || needle.isEmpty()) {
            return 0
        }
        if (needle.length() < MIN_TOKEN || !tokenSafe(needle)) {
            return occurrences(text, needle)
        }
        if (blob == null || blob.indexOf(needle) < 0) {
            return 0
        }
        int total = 0
        for (Iterator<Map.Entry<String, Integer>> entryIterator = tokens.entrySet().iterator();
             entryIterator.hasNext(); ) {
            Map.Entry<String, Integer> entry = entryIterator.next()
            String token = entry.key
            if (token.length() >= needle.length() && token.contains(needle)) {
                total += occurrences(token, needle) * entry.value
            }
        }
        return total
    }

    /* ---- workflow extension points --------------------------------------- */

    /*
     * The descriptor graph is already in memory: Jira hands it out of its own
     * workflow cache, and the token scan further down serialises that very same
     * graph to get its XML. Walking it therefore fetches nothing, it only
     * traverses what the script already holds.
     *
     * Everything here is duck-typed on purpose. The OSWorkflow descriptor
     * classes are never imported, so Fp stays loadable - and testable - without
     * Jira on the classpath, which is the contract the rest of this class keeps.
     */

    static final String KIND_POST_FUNCTION = "Post Function"
    static final String KIND_PRE_FUNCTION = "Pre Function"
    static final String KIND_CONDITION = "Condition"
    static final String KIND_VALIDATOR = "Validator"

    static final String ARG_CLASS_NAME = "class.name"
    static final String ARG_FULL_MODULE_KEY = "full.module.key"

    /*
     * What an app can do to workflows, as opposed to what it does.
     *
     * An app registering no workflow module cannot contribute an extension point
     * at all, and saying so in every card is filler. An app that registers one
     * and has none configured is the interesting middle: the capability is
     * installed and dormant, an administrator can enable it tomorrow, and no
     * usage report shows it precisely because it is not being used.
     *
     * Dormant needs one module proven enabled. An app whose modules are all
     * proven disabled has its own state, because it cannot contribute anything
     * until someone enables it, and None would say it has no modules at all.
     * Unknown is the state of an unreadable fact that could change the verdict:
     * a positive entry still wins, a proven enabled module survives a second
     * module of unknown state, and neither is ever guessed the other way round.
     */
    static final String CAPABILITY_NONE = "None"
    static final String CAPABILITY_DORMANT = "Dormant"
    static final String CAPABILITY_IN_USE = "In use"
    static final String CAPABILITY_DISABLED_ONLY = "Disabled modules only"
    static final String CAPABILITY_UNKNOWN = "Unknown"

    static String workflowCapability(int enabledModules, int disabledModules, int unknownModules,
                                     boolean moduleListUnread, boolean usageOpen,
                                     int extensionPointCount) {
        if (extensionPointCount > 0) {
            return CAPABILITY_IN_USE
        }
        if (enabledModules > 0) {
            return usageOpen ? CAPABILITY_UNKNOWN : CAPABILITY_DORMANT
        }
        if (unknownModules > 0 || moduleListUnread) {
            return CAPABILITY_UNKNOWN
        }
        return disabledModules > 0 ? CAPABILITY_DISABLED_ONLY : CAPABILITY_NONE
    }

    /* The same reason codes Scalpel uses for the same observations. */
    static final String DISABLED_MODULE_CLASS_UNAVAILABLE = "DISABLED_MODULE_CLASS_UNAVAILABLE"
    static final String ENABLED_MODULE_CLASS_UNAVAILABLE = "ENABLED_MODULE_CLASS_UNAVAILABLE"
    static final String MODULE_CLASS_UNAVAILABLE_ENABLEMENT_UNKNOWN = "MODULE_CLASS_UNAVAILABLE_ENABLEMENT_UNKNOWN"
    static final String MODULE_IMPLEMENTATION_READ_FAILED = "MODULE_IMPLEMENTATION_READ_FAILED"
    static final String MODULE_ENABLEMENT_UNAVAILABLE = "MODULE_ENABLEMENT_UNAVAILABLE"

    static final String OBSERVATION = "OBSERVATION"
    static final String INCOMPLETE = "INCOMPLETE"
    static final String READ_ERROR = "READ_ERROR"

    static final String CLASS_REFERENCES_MAY_BE_MISSING =
        " Class-based workflow references may be incomplete."

    static final Map<String, List<String>> MODULE_ISSUES = [
        (DISABLED_MODULE_CLASS_UNAVAILABLE): [OBSERVATION,
            "Disabled. Implementation class unavailable, as expected for a disabled module." +
            CLASS_REFERENCES_MAY_BE_MISSING],
        (ENABLED_MODULE_CLASS_UNAVAILABLE): [INCOMPLETE,
            "Enabled, but no implementation class was returned." + CLASS_REFERENCES_MAY_BE_MISSING],
        (MODULE_CLASS_UNAVAILABLE_ENABLEMENT_UNKNOWN): [INCOMPLETE,
            "Enablement unreadable and no implementation class was returned." +
            CLASS_REFERENCES_MAY_BE_MISSING],
        (MODULE_IMPLEMENTATION_READ_FAILED): [READ_ERROR,
            "The implementation class read failed." + CLASS_REFERENCES_MAY_BE_MISSING],
        (MODULE_ENABLEMENT_UNAVAILABLE): [READ_ERROR, "The module enablement could not be read."]
    ]

    /* Why a workflow position has no owner. */
    static final String OPEN_CLASS_CATALOG_INCOMPLETE = "WORKFLOW_CLASS_CATALOG_INCOMPLETE"
    static final String OPEN_AMBIGUOUS = "OWNERSHIP_AMBIGUOUS"
    static final String OPEN_NOT_PROVEN = "OWNER_NOT_PROVEN"
    static final String WALK_INCOMPLETE = "WORKFLOW_WALK_INCOMPLETE"

    static final String BY_MODULE_KEY = "Module key"
    static final String BY_MODULE_CLASS = "Module class"

    /* how the module behind an entry was named, which is not the same question
     * as which app owns it */
    static final String BY_MODULE_KEY_ARG = "full.module.key"
    static final String BY_DESCRIPTOR_ARGUMENT = "Descriptor argument"

    static Object safeCall(Object owner, String getter) {
        if (owner == null) {
            return null
        }
        try {
            return owner."$getter"()
        } catch (Throwable ignored) {
            return null
        }
    }

    static List<Object> listOf(Object owner, String getter) {
        Object value = safeCall(owner, getter)
        return value instanceof List ? (List<Object>) value : null
    }

    static String nullSafe(String value) {
        return value == null ? "" : value
    }

    static Integer intOf(Object owner, String getter) {
        Object raw = safeCall(owner, getter)
        return raw instanceof Number ? Integer.valueOf(((Number) raw).intValue()) : null
    }

    static String argOf(Object descriptor, String name) {
        Object args = safeCall(descriptor, "getArgs")
        if (!(args instanceof Map)) {
            return null
        }
        Object value = ((Map) args).get(name)
        return value == null ? null : value.toString()
    }

    /*
     * Argument values that could name a module, and only those.
     *
     * The measured shape this exists for is a namespaced identifier: ScriptRunner
     * registers one module per canned script, and the module key is a fixed
     * prefix followed by the canned class, which the entry repeats in an
     * argument. Three filters keep the material to that shape.
     *
     * A length floor of 8 was the first attempt and it was wrong. The risk is
     * not length, it is VOCABULARY: a condition or validator is configured with
     * system field ids and group names, and apps name their modules from the
     * same words. "assignee" is eight characters, and an app owning a module
     * called assignee-sync-function would have that validator confidently
     * mislabelled. So a value must also be namespaced - carry a dot - which no
     * field id, group name, role name or status name does, and which every
     * identifier that genuinely names a module does.
     *
     * The upper bound keeps whole inline scripts out of memory. They could never
     * match anything anyway, being longer than any module key.
     */
    static final int MIN_IDENTITY_LENGTH = 20
    static final int MAX_IDENTITY_LENGTH = 300

    static boolean couldNameAModule(String value) {
        return value != null &&
            value.length() >= MIN_IDENTITY_LENGTH &&
            value.length() <= MAX_IDENTITY_LENGTH &&
            value.indexOf((int) ('.' as char)) > 0
    }

    static List<String> identityArgs(Object descriptor) {
        List<String> values = new ArrayList<String>()
        Object args = safeCall(descriptor, "getArgs")
        if (!(args instanceof Map)) {
            return values
        }
        for (Iterator<?> entryIterator = ((Map) args).entrySet().iterator(); entryIterator.hasNext(); ) {
            Object entry = entryIterator.next()
            Map.Entry pair = (Map.Entry) entry
            String name = pair.getKey() == null ? "" : pair.getKey().toString()
            if (ARG_CLASS_NAME == name || ARG_FULL_MODULE_KEY == name) {
                continue
            }
            Object raw = pair.getValue()
            String value = raw == null ? null : raw.toString().trim()
            if (couldNameAModule(value) && !values.contains(value)) {
                values.add(value)
            }
        }
        Collections.sort(values)
        return values
    }

    /*
     * Which module of the owning app produced this entry, where the descriptor
     * did not say outright.
     *
     * Three narrowings, each answering a way this can go wrong.
     *
     * The candidate keys are WORKFLOW modules only. An app's full module list
     * holds web resources, servlets and REST modules, none of which can produce
     * a workflow entry, and every one of them is another chance to match the
     * wrong thing.
     *
     * The match is anchored at the end. The measured shape is a module key made
     * of a fixed prefix plus the identifier, so the identifier is a suffix.
     * Matching anywhere in the key buys no measured recall and admits a value
     * that happens to appear at the front of an unrelated key.
     *
     * And a module is reported ONLY when exactly one candidate matches. Two
     * candidates mean the descriptor cannot tell them apart, and a guess would
     * read like a measurement. It stays null then.
     *
     * What none of this defends against: a descriptor that misstates itself. A
     * workflow imported from XML carries whatever arguments its author wrote,
     * and an argument crafted to end a module key of the owning app will name
     * that module. The owner is still measured from class.name, so the error is
     * bounded to naming the wrong module of the right app, and the report says
     * the name was derived rather than read.
     */
    static void identifyModule(WorkflowExtension extension, Collection<String> ownerModuleKeys) {
        if (extension == null || extension.moduleKey != null ||
            ownerModuleKeys == null || extension.identity.isEmpty()) {
            return
        }
        String found = null
        for (Iterator<String> moduleKeyIterator = ownerModuleKeys.iterator(); moduleKeyIterator.hasNext(); ) {
            String moduleKey = moduleKeyIterator.next()
            if (moduleKey == null) {
                continue
            }
            boolean hit = false
            for (Iterator<String> valueIterator = extension.identity.iterator(); valueIterator.hasNext(); ) {
                String value = valueIterator.next()
                if (moduleKey.endsWith(value)) {
                    hit = true
                    break
                }
            }
            if (!hit) {
                continue
            }
            if (found != null) {
                return
            }
            found = moduleKey
        }
        if (found != null) {
            extension.moduleKey = found
            extension.moduleKeySource = BY_DESCRIPTOR_ARGUMENT
        }
    }

    /*
     * full.module.key carries the plugin key and the module key concatenated
     * with NO separator between them. AbstractWorkflowAction.getFullModuleKey
     * builds it through makeConcatWithConstants, whose recipe is two
     * placeholders and no literal text at all, and the workflow Jira itself
     * ships proves it: plugin key com.atlassian.jira.plugin.system.workflow plus
     * module key assigntocurrentuser-function reads, in the descriptor,
     * com.atlassian.jira.plugin.system.workflowassigntocurrentuser-function.
     *
     * The value therefore cannot be split on a separator. It is matched by
     * prefix, and the LONGEST matching plugin key wins: where com.acme.app and
     * com.acme.app.pro are both installed, the shorter key would otherwise
     * claim every module belonging to the longer one.
     *
     * The arg is written for POST FUNCTIONS ONLY. Measured on Jira 11.3.8:
     * AddWorkflowTransitionFunctionParams and EditWorkflowTransitionPostFunctionParams
     * write it, AddWorkflowTransitionConditionParams and
     * AddWorkflowTransitionValidatorParams do not. An app condition or validator
     * therefore reaches the descriptor carrying class.name and nothing else,
     * which is why the class index below is not a nicety but the only path that
     * finds them at all.
     */
    static String fullModuleOwner(String fullModuleKey, Collection<String> pluginKeys) {
        if (fullModuleKey == null || fullModuleKey.isEmpty() || pluginKeys == null) {
            return null
        }
        String best = null
        for (Iterator<String> candidateIterator = pluginKeys.iterator(); candidateIterator.hasNext(); ) {
            String candidate = candidateIterator.next()
            if (candidate == null || candidate.isEmpty()) {
                continue
            }
            if (fullModuleKey.startsWith(candidate) &&
                (best == null || candidate.length() > best.length())) {
                best = candidate
            }
        }
        return best
    }

    static String moduleKeyOf(String fullModuleKey, String ownerPluginKey) {
        if (fullModuleKey == null || ownerPluginKey == null ||
            !fullModuleKey.startsWith(ownerPluginKey)) {
            return null
        }
        String remainder = fullModuleKey.substring(ownerPluginKey.length())
        return remainder.isEmpty() ? null : remainder
    }

    /*
     * Ownership of one extension point, in the order the evidence deserves.
     *
     * This lives here rather than inline in the report body because it is the
     * rule that was wrong once already: the class path was written off as an
     * edge case for descriptor imports, when it is in fact the ONLY path that
     * finds an app condition or validator.
     */
    static void resolveOwner(WorkflowExtension extension, Collection<String> pluginKeys,
                             Map<String, String> implementationClassOwners,
                             Map<String, String> moduleClassOwners) {
        if (extension == null) {
            return
        }
        String owner = fullModuleOwner(extension.fullModuleKey, pluginKeys)
        if (owner != null) {
            extension.ownerPluginKey = owner
            extension.moduleKey = moduleKeyOf(extension.fullModuleKey, owner)
            extension.attribution = BY_MODULE_KEY
            if (extension.moduleKey != null) {
                extension.moduleKeySource = BY_MODULE_KEY_ARG
            }
            return
        }
        if (extension.className == null) {
            return
        }
        String byClass = implementationClassOwners == null ?
            null : implementationClassOwners.get(extension.className)
        if (byClass == null && moduleClassOwners != null) {
            byClass = moduleClassOwners.get(extension.className)
        }
        if (byClass != null) {
            extension.ownerPluginKey = byClass
            extension.attribution = BY_MODULE_CLASS
        }
    }

    /* ---- workflow modules: registered, enabled, and what their class says ---- */

    static boolean isAppClassName(String className) {
        return className != null && !className.startsWith("java.") && !className.startsWith("groovy.")
    }

    /*
     * A workflow module is recognised by the method its descriptor declares, never
     * by what that method returns. getImplementationClass() on jira-core 10.3.19 and
     * 11.3.8 only reads a field that disabled() clears, so a null is the ordinary
     * answer of a disabled module and proves nothing about the module existing.
     * The meta class lookup invokes nothing, and instanceof would need a Jira type
     * here, which would cost these helpers their offline tests.
     */
    static boolean isWorkflowModule(Object descriptor) {
        Object method = descriptor.getMetaClass().getMetaMethod("getImplementationClass", new Object[0])
        return method != null && Class.isAssignableFrom(method.getReturnType())
    }

    static Boolean readModuleEnablement(Object pluginAccessor, String completeKey, List<String> sink) {
        try {
            return Boolean.valueOf(pluginAccessor.isPluginModuleEnabled(completeKey))
        } catch (Throwable error) {
            note(sink, "module enabled flag " + completeKey, error)
            return null
        }
    }

    /* A module class feeds the class index and the text scan, so losing one limits both. */
    static String readModuleClass(Object descriptor, String completeKey, List<String> sink) {
        try {
            Class<?> moduleClass = (Class<?>) descriptor.getModuleClass()
            return moduleClass == null ? null : moduleClass.getName()
        } catch (Throwable error) {
            note(sink, "module class " + completeKey, error)
            return null
        }
    }

    /*
     * A plugin the report filters do not list still owns its modules. The filters decide
     * which apps get a row, not which classes have an owner: Jira's own functions are
     * class-only entries of system plugins, and leaving those out of the index made every
     * one of them read as having no proven owner.
     *
     * So every plugin joins the owner index under the same rules, without a row or a
     * number of its own. Only what attribution needs is read: the enablement and the class
     * of a workflow module, and the module class of the weaker index. A failure lands in
     * the report-wide diagnostics, because no app card exists to carry it, and it is caught
     * for the whole plugin, because this reads plugins the report never touched before and
     * must not be able to end it.
     */
    static AppFootprint readHiddenPlugin(Object plugin, Object pluginAccessor,
                                         Map<String, String> moduleClassOwners,
                                         Collection<WorkflowModuleRead> reads,
                                         Collection<String> unreadModuleLists, List<String> sink) {
        String pluginKey = plugin.getKey()
        AppFootprint hidden = new AppFootprint(pluginKey: pluginKey, displayName: pluginKey, hiddenByFilter: true)
        try {
            hidden.displayName = plugin.getName() ?: pluginKey
            for (Object descriptor : plugin.getModuleDescriptors()) {
                String moduleKey = descriptor.getKey()
                String completeKey = descriptor.getCompleteKey()
                String moduleClass = readModuleClass(descriptor, completeKey, hidden.diagnostics)
                if (isAppClassName(moduleClass)) {
                    moduleClassOwners.putIfAbsent(moduleClass, pluginKey)
                }
                if (isWorkflowModule(descriptor)) {
                    Boolean enabled = readModuleEnablement(pluginAccessor, completeKey, hidden.diagnostics)
                    WorkflowModuleRead read = readWorkflowModule(descriptor, pluginKey, moduleKey, completeKey, enabled)
                    reads.add(read)
                    hidden.recordWorkflowModule(read)
                }
            }
        } catch (Throwable error) {
            note(hidden.diagnostics, "module descriptors", error)
            hidden.workflowModuleListUnread = true
            unreadModuleLists.add(pluginKey)
        }
        for (Iterator<String> entryIterator = hidden.diagnostics.iterator(); entryIterator.hasNext(); ) {
            String entry = entryIterator.next()
            sink.add("hidden app " + pluginKey + ": " + entry)
        }
        return hidden
    }

    /* A position whose owner has no row here. It is neither open nor any listed app's. */
    static int hiddenOwnerPositions(Collection<WorkflowExtension> extensions, Collection<AppFootprint> apps) {
        Set<String> listed = new HashSet<String>()
        for (Iterator<AppFootprint> appIterator = apps.iterator(); appIterator.hasNext(); ) {
            AppFootprint app = appIterator.next()
            listed.add(app.pluginKey)
        }
        int count = 0
        for (Iterator<WorkflowExtension> extensionIterator = extensions.iterator(); extensionIterator.hasNext(); ) {
            WorkflowExtension extension = extensionIterator.next()
            if (extension.ownerPluginKey != null && !listed.contains(extension.ownerPluginKey)) {
                count++
            }
        }
        return count
    }

    /*
     * Reads the class exactly once, and keeps a getter that answered null apart from
     * one that threw, which safeCall cannot. Null for anything but a workflow module.
     */
    static WorkflowModuleRead readWorkflowModule(Object descriptor, String pluginKey, String moduleKey,
                                                 String completeKey, Boolean enabled) {
        WorkflowModuleRead read = new WorkflowModuleRead(pluginKey: pluginKey, moduleKey: moduleKey,
            completeKey: completeKey, enabled: enabled)
        try {
            if (!isWorkflowModule(descriptor)) {
                return null
            }
            Class<?> implementation = (Class<?>) descriptor.getImplementationClass()
            read.className = implementation == null ? null : implementation.getName()
        } catch (Throwable error) {
            read.failure = errorDetail(error)
        }
        return read
    }

    /*
     * Key and prefix attribution stay exactly as resolveOwner decides them. What is
     * added is the class path's honesty about its own population: a module whose class
     * was not read may be the owner of any class-only position, so the position stays
     * open with both named. A proven disabled module does not contest a read class,
     * because its missing class is the expected state and says nothing against the
     * reader. It can still be behind a class nobody read, and is named there.
     *
     * An open position has no owner and therefore lands in no app's numbers. It is kept
     * on the extension so the report can count and list it.
     */
    static void attributeExtensions(List<WorkflowExtension> extensions, Collection<String> pluginKeys,
                                    Map<String, String> moduleClassOwners,
                                    Collection<WorkflowModuleRead> reads,
                                    Collection<String> unreadModuleLists) {
        Map<String, String> firstClassOwners = new HashMap<String, String>()
        Map<String, Set<String>> classReaders = new HashMap<String, Set<String>>()
        Map<String, Set<String>> keysByPlugin = new HashMap<String, Set<String>>()
        Set<String> contenders = new TreeSet<String>(unreadModuleLists)
        Set<String> disabledGaps = new TreeSet<String>()
        for (Iterator<WorkflowModuleRead> readIterator = reads.iterator(); readIterator.hasNext(); ) {
            WorkflowModuleRead read = readIterator.next()
            if (read.className != null) {
                if (isAppClassName(read.className)) {
                    firstClassOwners.putIfAbsent(read.className, read.pluginKey)
                    classReaders.computeIfAbsent(read.className) { new TreeSet<String>() }.add(read.pluginKey)
                }
            } else if (read.competesForClass()) {
                contenders.add(read.pluginKey)
            } else {
                disabledGaps.add(read.pluginKey)
            }
            if (read.moduleKey != null && !read.moduleKey.isEmpty()) {
                keysByPlugin.computeIfAbsent(read.pluginKey) { new TreeSet<String>() }.add(read.moduleKey)
            }
        }
        disabledGaps.removeAll(contenders)

        for (Iterator<WorkflowExtension> extensionIterator = extensions.iterator(); extensionIterator.hasNext(); ) {
            WorkflowExtension extension = extensionIterator.next()
            resolveOwner(extension, pluginKeys, firstClassOwners, moduleClassOwners)
            settleClassOwner(extension, classReaders.get(extension.className), contenders, disabledGaps)
            if (extension.ownerPluginKey != null) {
                identifyModule(extension, keysByPlugin.get(extension.ownerPluginKey))
            }
        }
    }

    static void settleClassOwner(WorkflowExtension extension, Set<String> readers,
                                 Set<String> contenders, Set<String> disabledGaps) {
        if (BY_MODULE_KEY == extension.attribution) {
            return
        }
        String owner = extension.ownerPluginKey
        if (owner == null) {
            if (extension.className != null && !(contenders.isEmpty() && disabledGaps.isEmpty())) {
                openPosition(extension, OPEN_CLASS_CATALOG_INCOMPLETE, contenders, disabledGaps)
            } else {
                openPosition(extension, OPEN_NOT_PROVEN, Collections.<String>emptySet(), Collections.<String>emptySet())
            }
            return
        }
        Set<String> candidates = new TreeSet<String>(contenders)
        candidates.remove(owner)
        boolean ambiguous = readers != null && readers.size() > 1
        if (!ambiguous && candidates.isEmpty()) {
            return
        }
        candidates.add(owner)
        if (readers != null) {
            candidates.addAll(readers)
        }
        openPosition(extension, ambiguous ? OPEN_AMBIGUOUS : OPEN_CLASS_CATALOG_INCOMPLETE,
            candidates, Collections.<String>emptySet())
    }

    static void openPosition(WorkflowExtension extension, String reason, Set<String> candidates,
                             Set<String> disabledCandidates) {
        extension.ownerPluginKey = null
        extension.attribution = null
        extension.openReason = reason
        extension.openCandidates = new ArrayList<String>(candidates)
        extension.openDisabledCandidates = new ArrayList<String>(disabledCandidates)
    }

    /* Tells each app what the attribution left open for it. Runs before finish(). */
    static void markOpenPositions(Collection<AppFootprint> apps, Collection<WorkflowExtension> extensions,
                                  boolean walkComplete) {
        Map<String, Integer> counts = new HashMap<String, Integer>()
        for (Iterator<WorkflowExtension> extensionIterator = extensions.iterator(); extensionIterator.hasNext(); ) {
            WorkflowExtension extension = extensionIterator.next()
            for (Iterator<String> candidateIterator = extension.openCandidates.iterator();
                 candidateIterator.hasNext(); ) {
                String candidate = candidateIterator.next()
                counts.merge(candidate, Integer.valueOf(1), { Integer a, Integer b -> a + b })
            }
        }
        for (Iterator<AppFootprint> appIterator = apps.iterator(); appIterator.hasNext(); ) {
            AppFootprint app = appIterator.next()
            app.openWorkflowPositions = counts.getOrDefault(app.pluginKey, Integer.valueOf(0)).intValue()
            app.workflowWalkIncomplete = !walkComplete
        }
    }

    /* One row per class and reason. The count is exact; only the examples are cut, and the
     * result says so. */
    static final int OPEN_POSITION_EXAMPLES = 5

    static List<Map<String, Object>> groupOpenPositions(Collection<WorkflowExtension> extensions) {
        Map<String, Map<String, Object>> groups = new TreeMap<String, Map<String, Object>>()
        for (Iterator<WorkflowExtension> extensionIterator = extensions.iterator(); extensionIterator.hasNext(); ) {
            WorkflowExtension extension = extensionIterator.next()
            if (extension.openReason == null) {
                continue
            }
            String evidence = extension.className ?: (extension.fullModuleKey ?:
                (extension.type != null ? "type: " + extension.type : "no class or type"))
            String key = evidence + " " + extension.openReason
            Map<String, Object> group = groups.get(key)
            if (group == null) {
                group = [evidence: evidence, reason: extension.openReason, positions: 0,
                         kinds: new TreeSet<String>(), workflows: new TreeSet<String>(),
                         candidates: extension.openCandidates,
                         disabledCandidates: extension.openDisabledCandidates,
                         examples: new ArrayList<String>(), examplesTruncated: false] as LinkedHashMap
                groups.put(key, group)
            }
            group.positions = ((int) group.positions) + 1
            if (extension.kind != null) {
                ((Set<String>) group.kinds).add(extension.kind)
            }
            ((Set<String>) group.workflows).add(nullSafe(extension.workflowName))
            List<String> examples = (List<String>) group.examples
            if (examples.size() < OPEN_POSITION_EXAMPLES) {
                examples.add(nullSafe(extension.workflowName) + " / " +
                    (extension.transitionName ?: nullSafe(extension.scope)) + " / " +
                    nullSafe(extension.kind) + " #" + extension.position)
            } else {
                group.examplesTruncated = true
            }
        }
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>()
        for (Iterator<Map<String, Object>> groupIterator = groups.values().iterator(); groupIterator.hasNext(); ) {
            Map<String, Object> group = groupIterator.next()
            group.kinds = new ArrayList<String>((Set<String>) group.kinds)
            group.workflows = ((Set<String>) group.workflows).size()
            result.add(group)
        }
        /* a row an app could be behind comes first, whatever the alphabet says */
        result.sort { Map<String, Object> group ->
            !((List) group.candidates).isEmpty() ? 0 : (!((List) group.disabledCandidates).isEmpty() ? 1 : 2)
        }
        return result
    }

    static int openPositionTotal(Collection<Map<String, Object>> groups) {
        int total = 0
        for (Iterator<Map<String, Object>> groupIterator = groups.iterator(); groupIterator.hasNext(); ) {
            Map<String, Object> group = groupIterator.next()
            total += (int) group.positions
        }
        return total
    }

    static List<Map<String, Object>> workflowModuleDiagnostics(Collection<AppFootprint> apps) {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>()
        for (Iterator<AppFootprint> appIterator = apps.iterator(); appIterator.hasNext(); ) {
            AppFootprint app = appIterator.next()
            rows.addAll(app.workflowModuleDiagnostics())
        }
        return rows
    }

    static Map<String, Object> workflowAttributionMap(Collection<AppFootprint> apps,
                                                      List<Map<String, Object>> groups, boolean complete) {
        return [
            unattributedExtensionPoints: openPositionTotal(groups),
            complete: complete,
            positions: groups,
            moduleDiagnostics: workflowModuleDiagnostics(apps)
        ] as LinkedHashMap
    }

    /* New columns only ever go at the end, so that every existing one keeps its position. */
    static final String WORKFLOW_CSV_COLUMNS =
        "workflowModulesEnabled,workflowModulesDisabled,workflowModulesUnknown,workflowModuleDiagnostics," +
        "openWorkflowPositions,unattributedExtensionPoints,unattributedExtensionPointReasons," +
        "extensionPointsOfHiddenApps,hiddenWorkflowModuleDiagnostics,orderingUnknown"

    static String moduleNotesCell(Collection<AppFootprint> apps) {
        List<String> notes = new ArrayList<String>()
        for (Iterator<Map<String, Object>> rowIterator = workflowModuleDiagnostics(apps).iterator();
             rowIterator.hasNext(); ) {
            Map<String, Object> row = rowIterator.next()
            notes.add(row.module + " " + row.code)
        }
        return csv(String.join(" | ", notes))
    }

    /* The report-wide totals repeat in every row: this format has no summary line. */
    static String workflowCsvCells(AppFootprint app, List<Map<String, Object>> groups,
                                   Collection<AppFootprint> hiddenApps, int hiddenPositions) {
        Map<String, Integer> reasons = new TreeMap<String, Integer>()
        for (Iterator<Map<String, Object>> groupIterator = groups.iterator(); groupIterator.hasNext(); ) {
            Map<String, Object> group = groupIterator.next()
            reasons.merge((String) group.reason, (Integer) group.positions, { Integer a, Integer b -> a + b })
        }
        List<String> reasonCells = new ArrayList<String>()
        for (Iterator<Map.Entry<String, Integer>> reasonIterator = reasons.entrySet().iterator();
             reasonIterator.hasNext(); ) {
            Map.Entry<String, Integer> reason = reasonIterator.next()
            reasonCells.add(reason.key + "=" + reason.value)
        }
        if (app.workflowWalkIncomplete) {
            reasonCells.add(WALK_INCOMPLETE)
        }
        return [app.workflowModulesEnabled, app.workflowModulesDisabled, app.workflowModulesUnknown,
                moduleNotesCell([app]), app.openWorkflowPositions, openPositionTotal(groups),
                csv(String.join(" | ", reasonCells)), hiddenPositions, moduleNotesCell(hiddenApps),
                app.orderingUnknownCount].join(",")
    }

    /* ---- what the report says about it ---------------------------------------- */

    static String moduleStateLabel(Boolean enabled) {
        return enabled == null ? "Unknown" : (enabled ? "Enabled" : "Disabled")
    }

    /* The empty state of the extension point section. Only ever shown without an entry. */
    static String capabilityNote(AppFootprint app, Locale locale) {
        String modules = number(app.workflowModuleKeys.size(), locale)
        if (CAPABILITY_DORMANT == app.workflowCapability) {
            return "Dormant capability. This app registers " + modules + " workflow extension module(s) " +
                "and none of them is configured in any workflow on this instance. Nothing uses it today, " +
                "and nothing stops an administrator from using it tomorrow."
        }
        if (CAPABILITY_DISABLED_ONLY == app.workflowCapability) {
            return "Disabled modules only. This app registers " + modules + " workflow extension module(s) " +
                "and every one of them is disabled, so no position is attributed to it here. A workflow can " +
                "still carry an entry of a disabled module: see the workflow attribution notes of this report."
        }
        if (CAPABILITY_UNKNOWN == app.workflowCapability) {
            return "Unknown. Whether this app contributes to a workflow could not be established. " +
                (app.workflowModuleListUnread ? "Its module list could not be read. " : "") +
                (app.workflowModulesUnknown > 0 ? "The state of " + number(app.workflowModulesUnknown, locale) +
                    " module(s) could not be read. " : "") +
                (app.openWorkflowPositions > 0 ? "It is a possible owner of " +
                    number(app.openWorkflowPositions, locale) + " unattributed position(s). " : "") +
                (app.workflowWalkIncomplete ? "At least one workflow could not be walked." : "")
        }
        return ""
    }

    static String extensionPointCell(AppFootprint app, Locale locale) {
        if (CAPABILITY_DORMANT == app.workflowCapability) {
            return '<span class="muted" title="Workflow modules are installed but none is configured">dormant</span>'
        }
        if (CAPABILITY_DISABLED_ONLY == app.workflowCapability) {
            return '<span class="muted" title="Every workflow module of this app is disabled">disabled</span>'
        }
        if (CAPABILITY_UNKNOWN == app.workflowCapability) {
            return '<span class="warn" title="Could not be established, see the app\'s workflow section">unknown</span>'
        }
        boolean lowerBound = app.openWorkflowPositions > 0 || app.workflowWalkIncomplete
        return html(number(app.extensionPointCount, locale)) + (lowerBound ?
            '<span class="warn" title="Incomplete, lower bound">&#42;</span>' : "")
    }

    static String orderingCell(AppFootprint app, Locale locale) {
        String count = html(number(app.orderingRiskCount, locale))
        return (app.orderingRiskCount > 0 ? '<span class="warn">' + count + '</span>' : count) +
            (app.orderingUnknownCount > 0 ? '<span class="warn" title="A post function of this app has an entry ' +
                'of unknown owner behind it, this is a lower bound">&#42;</span>' : "")
    }

    static String extensionPointLabel(AppFootprint app, Locale locale) {
        if (app.extensionPointCount > 0) {
            return " &middot; " + number(app.postFunctionCount, locale) + " Post Fn"
        }
        String modules = number(app.workflowModuleKeys.size(), locale)
        if (CAPABILITY_DORMANT == app.workflowCapability) {
            return " &middot; " + modules + " available"
        }
        if (CAPABILITY_DISABLED_ONLY == app.workflowCapability) {
            return " &middot; " + modules + " disabled"
        }
        return ""
    }

    /* One app's module notes, for its own card. */
    static String workflowModuleNotesHtml(AppFootprint app) {
        List<Map<String, Object>> rows = app.workflowModuleDiagnostics()
        if (rows.isEmpty()) {
            return ""
        }
        StringBuilder out = new StringBuilder('    <ul class="impact-reasons">\n')
        for (Iterator<Map<String, Object>> rowIterator = rows.iterator(); rowIterator.hasNext(); ) {
            Map<String, Object> row = rowIterator.next()
            out.append('        <li><span class="mono">').append(html(row.module))
                .append('</span>: ').append(html(row.reason)).append('</li>\n')
        }
        return out.append('    </ul>\n').toString()
    }

    private static void tableRow(StringBuilder out, List<Object> cells) {
        out.append('            <tr>')
        for (Iterator<?> cellIterator = cells.iterator(); cellIterator.hasNext(); ) {
            Object cell = cellIterator.next()
            out.append('<td>').append(html(cell)).append('</td>')
        }
        out.append('</tr>\n')
    }

    private static void tableHead(StringBuilder out, List<String> columns) {
        out.append('    <div class="table-wrap">\n        <table>\n            <thead><tr>')
        for (Iterator<String> columnIterator = columns.iterator(); columnIterator.hasNext(); ) {
            String column = columnIterator.next()
            out.append('<th>').append(html(column)).append('</th>')
        }
        out.append('</tr></thead>\n            <tbody>\n')
    }

    private static void tableFoot(StringBuilder out) {
        out.append('            </tbody>\n        </table>\n    </div>\n')
    }

    /*
     * The report-wide list of what the attribution could not settle. It is shown even
     * where nothing failed: a disabled module is not a read error, so the measurement
     * notes box would stay away, and silence is exactly how this defect got through.
     */
    static String workflowAttributionHtml(Collection<AppFootprint> apps, List<Map<String, Object>> groups,
                                          boolean walkComplete, Locale locale) {
        List<Map<String, Object>> notes = workflowModuleDiagnostics(apps)
        if (notes.isEmpty() && groups.isEmpty()) {
            return ""
        }
        boolean degraded = notes.any { OBSERVATION != it.kind } ||
            groups.any { !((List) it.candidates).isEmpty() }
        StringBuilder out = new StringBuilder('<div class="').append(degraded ? DIAG_WARN : DIAG_INFO)
            .append('">\n    <strong>Workflow attribution</strong>\n')
        if (!notes.isEmpty()) {
            out.append('    <details>\n        <summary>').append(html(number(notes.size(), locale)))
                .append(' workflow module note(s)</summary>\n')
            tableHead(out, ["App", "Module", "State", "Code", "Reason"])
            for (Iterator<Map<String, Object>> noteIterator = notes.iterator(); noteIterator.hasNext(); ) {
                Map<String, Object> note = noteIterator.next()
                tableRow(out, [String.valueOf(note.appName) +
                    (note.hidden ? " (not listed by the current filters)" : ""),
                    note.module, note.state, note.code, note.reason])
            }
            tableFoot(out)
            out.append('    </details>\n')
        }
        if (!groups.isEmpty()) {
            out.append('    <details>\n        <summary>').append(html(number(openPositionTotal(groups), locale)))
                .append(' workflow position(s) without an owner')
                .append(walkComplete ? '' : ', a lower bound because a workflow could not be walked')
                .append('</summary>\n        <p>These positions are in no app\'s numbers: no installed plugin ')
                .append('was proven to own them. Where an app could be behind a position, it is named.</p>\n')
            tableHead(out, ["Class or key", "Positions", "Kinds", "Workflows", "Reason",
                            "Possible owners", "Possible, module disabled", "Examples"])
            for (Iterator<Map<String, Object>> groupIterator = groups.iterator(); groupIterator.hasNext(); ) {
                Map<String, Object> group = groupIterator.next()
                tableRow(out, [group.evidence, number((Number) group.positions, locale),
                    String.join(", ", (List<String>) group.kinds), number((Number) group.workflows, locale),
                    group.reason, String.join(", ", (List<String>) group.candidates),
                    String.join(", ", (List<String>) group.disabledCandidates),
                    String.join("; ", (List<String>) group.examples) + (group.examplesTruncated ? "; ..." : "")])
            }
            tableFoot(out)
            out.append('    </details>\n')
        }
        return out.append('</div>\n').toString()
    }

    /*
     * One chain, in document order. The index is the whole point of this walk:
     * a post function that is not last has something running behind it, and on
     * Data Center that something runs synchronously, in exactly this position.
     */
    static void readChain(List<Object> entries, String kind, String chain, String scope,
                          Integer transitionId, String transitionName,
                          List<WorkflowExtension> sink) {
        if (entries == null || entries.isEmpty()) {
            return
        }
        int length = entries.size()
        for (int index = 0; index < length; index++) {
            Object entry = entries.get(index)
            if (entry == null) {
                continue
            }
            WorkflowExtension extension = new WorkflowExtension()
            extension.kind = kind
            extension.chain = chain
            extension.scope = scope
            extension.transitionId = transitionId
            extension.transitionName = transitionName
            extension.position = index + 1
            extension.chainLength = length
            extension.type = (String) safeCall(entry, "getType")
            extension.className = argOf(entry, ARG_CLASS_NAME)
            extension.fullModuleKey = argOf(entry, ARG_FULL_MODULE_KEY)
            extension.identity.addAll(identityArgs(entry))
            sink.add(extension)
        }
    }

    static boolean isConditionGroup(Object candidate) {
        return safeCall(candidate, "getConditions") instanceof List
    }

    /*
     * Conditions nest. A ConditionsDescriptor holds either plain conditions or
     * further groups, which is how the AND / OR blocks of a transition are
     * expressed. The path label keeps that nesting visible rather than
     * flattening it, because a condition inside an OR branch does not gate the
     * transition the way a top-level one does.
     */
    static void readConditions(Object group, String chain, String scope,
                               Integer transitionId, String transitionName,
                               List<WorkflowExtension> sink, int depth) {
        if (group == null || depth > 12) {
            return
        }
        List members = (List) safeCall(group, "getConditions")
        if (members == null || members.isEmpty()) {
            return
        }
        String groupType = (String) safeCall(group, "getType")
        String label = groupType == null || groupType.isEmpty() ? chain : chain + " (" + groupType + ")"

        List<Object> leaves = new ArrayList<Object>()
        List<Object> nested = new ArrayList<Object>()
        for (Iterator<?> memberIterator = members.iterator(); memberIterator.hasNext(); ) {
            Object member = memberIterator.next()
            if (member == null) {
                continue
            }
            if (isConditionGroup(member)) {
                nested.add(member)
            } else {
                leaves.add(member)
            }
        }
        readChain(leaves, KIND_CONDITION, label, scope, transitionId, transitionName, sink)
        int branch = 0
        for (Iterator<?> childIterator = nested.iterator(); childIterator.hasNext(); ) {
            Object child = childIterator.next()
            branch++
            readConditions(child, label + " / group " + branch, scope,
                transitionId, transitionName, sink, depth + 1)
        }
    }

    static void readResult(Object result, String chain, String scope,
                           Integer transitionId, String transitionName,
                           List<WorkflowExtension> sink) {
        if (result == null) {
            return
        }
        readChain(listOf(result, "getPreFunctions"), KIND_PRE_FUNCTION, chain + " pre-functions",
            scope, transitionId, transitionName, sink)
        readChain(listOf(result, "getValidators"), KIND_VALIDATOR, chain + " validators",
            scope, transitionId, transitionName, sink)
        readChain(listOf(result, "getPostFunctions"), KIND_POST_FUNCTION, chain + " post-functions",
            scope, transitionId, transitionName, sink)
    }

    static void readAction(Object action, String scope, List<WorkflowExtension> sink) {
        if (action == null) {
            return
        }
        Integer transitionId = intOf(action, "getId")
        String transitionName = (String) safeCall(action, "getName")

        readChain(listOf(action, "getValidators"), KIND_VALIDATOR, "transition validators",
            scope, transitionId, transitionName, sink)
        readChain(listOf(action, "getPreFunctions"), KIND_PRE_FUNCTION, "transition pre-functions",
            scope, transitionId, transitionName, sink)
        readChain(listOf(action, "getPostFunctions"), KIND_POST_FUNCTION, "transition post-functions",
            scope, transitionId, transitionName, sink)

        readConditions(safeCall(safeCall(action, "getRestriction"), "getConditionsDescriptor"),
            "transition conditions", scope, transitionId, transitionName, sink, 0)

        readResult(safeCall(action, "getUnconditionalResult"), "unconditional result",
            scope, transitionId, transitionName, sink)

        List<Object> conditional = listOf(action, "getConditionalResults")
        if (conditional != null) {
            int branch = 0
            for (Iterator<?> resultIterator = conditional.iterator(); resultIterator.hasNext(); ) {
                Object result = resultIterator.next()
                branch++
                String chain = "conditional result " + branch
                readConditions(result, chain + " conditions", scope,
                    transitionId, transitionName, sink, 0)
                readResult(result, chain, scope, transitionId, transitionName, sink)
            }
        }
    }

    static void collectActions(Collection<Object> source, Set<Integer> seen, List<Object> sink) {
        if (source == null) {
            return
        }
        for (Iterator<?> actionIterator = source.iterator(); actionIterator.hasNext(); ) {
            Object action = actionIterator.next()
            if (action == null) {
                continue
            }
            Integer id = intOf(action, "getId")
            if (id != null && !seen.add(id)) {
                continue
            }
            sink.add(action)
        }
    }

    /*
     * Fallback for the case where the JiraWorkflow itself is unavailable - the
     * tests run this path. A common action is referenced by every step that
     * offers it, so the identity set is what keeps it from being counted twice.
     */
    static List<Object> descriptorActions(Object descriptor) {
        List<Object> actions = new ArrayList<Object>()
        Set<Integer> seen = new HashSet<Integer>()
        collectActions(listOf(descriptor, "getInitialActions"), seen, actions)
        collectActions(listOf(descriptor, "getGlobalActions"), seen, actions)
        Object common = safeCall(descriptor, "getCommonActions")
        if (common instanceof Map) {
            collectActions(((Map) common).values(), seen, actions)
        }
        List<Object> steps = listOf(descriptor, "getSteps")
        if (steps != null) {
            for (Iterator<?> stepIterator = steps.iterator(); stepIterator.hasNext(); ) {
                Object step = stepIterator.next()
                collectActions(listOf(step, "getActions"), seen, actions)
            }
        }
        return actions
    }

    static String scopeOf(Object workflow, Object action) {
        if (workflow == null || action == null) {
            return "Transition"
        }
        try {
            if (workflow.isInitialAction(action)) {
                return "Initial"
            }
            if (workflow.isGlobalAction(action)) {
                return "Global"
            }
            if (workflow.isCommonAction(action)) {
                return "Common"
            }
        } catch (Throwable ignored) {
            return "Transition"
        }
        return "Transition"
    }

    static List<WorkflowExtension> walkWorkflow(Object workflow, Object descriptor,
                                                List<String> diagnostics) {
        List<WorkflowExtension> sink = new ArrayList<WorkflowExtension>()
        if (descriptor == null) {
            return sink
        }

        /*
         * getAllActions() is Jira's own deduplicated view over ordinary, global,
         * initial and common actions. Walking the steps by hand would report a
         * common action once per step that references it.
         */
        Collection actions = null
        if (workflow != null) {
            try {
                actions = (Collection) workflow.getAllActions()
            } catch (Throwable error) {
                note(diagnostics, "transition inventory", error)
            }
        }
        if (actions == null) {
            actions = descriptorActions(descriptor)
        }
        for (Iterator<?> actionIterator = actions.iterator(); actionIterator.hasNext(); ) {
            Object action = actionIterator.next()
            readAction(action, scopeOf(workflow, action), sink)
        }

        /* Step level functions are rare in practice, but they exist and they run. */
        List<Object> steps = listOf(descriptor, "getSteps")
        if (steps != null) {
            for (Iterator<?> stepIterator = steps.iterator(); stepIterator.hasNext(); ) {
                Object step = stepIterator.next()
                Integer stepId = intOf(step, "getId")
                String stepName = (String) safeCall(step, "getName")
                readChain(listOf(step, "getPreFunctions"), KIND_PRE_FUNCTION, "step pre-functions",
                    "Step", stepId, stepName, sink)
                readChain(listOf(step, "getPostFunctions"), KIND_POST_FUNCTION, "step post-functions",
                    "Step", stepId, stepName, sink)
            }
        }

        readConditions(safeCall(descriptor, "getGlobalConditions"), "global conditions",
            "Workflow", null, null, sink, 0)

        return sink
    }

    /*
     * Only a proven foreign owner makes a dependency. An entry of unknown owner may be the
     * app's own, so it proves nothing either way: the answer stays open rather than yes,
     * and a proven one settles it however many others stay unknown. Same terms as Scalpel.
     */
    static final String ORDERING_YES = "YES"
    static final String ORDERING_NO = "NO"
    static final String ORDERING_UNKNOWN = "UNKNOWN"
    static final String ORDERING_NOT_APPLICABLE = "NOT_APPLICABLE"

    /*
     * Ordering, computed once ownership is known. "Followed by other" counts the
     * entries behind this one in the SAME chain that a different owner provides,
     * native Jira functions included - that is the dependency a migration off
     * Data Center has to reason about. Entries from separate conditional
     * branches never share a chain, so they are never compared.
     */
    static void markOrdering(List<WorkflowExtension> extensions) {
        if (extensions == null || extensions.isEmpty()) {
            return
        }
        Map<String, List<WorkflowExtension>> chains = new LinkedHashMap<String, List<WorkflowExtension>>()
        for (Iterator<WorkflowExtension> extensionIterator = extensions.iterator(); extensionIterator.hasNext(); ) {
            WorkflowExtension extension = extensionIterator.next()
            String key = extension.workflowName + " " + extension.transitionId +
                " " + extension.scope + " " + extension.chain
            List<WorkflowExtension> bucket = chains.get(key)
            if (bucket == null) {
                bucket = new ArrayList<WorkflowExtension>()
                chains.put(key, bucket)
            }
            bucket.add(extension)
        }
        for (Iterator<List<WorkflowExtension>> bucketIterator = chains.values().iterator();
             bucketIterator.hasNext(); ) {
            List<WorkflowExtension> bucket = bucketIterator.next()
            bucket.sort { WorkflowExtension a, WorkflowExtension b ->
                Integer.compare(a.position, b.position)
            }
            int size = bucket.size()
            for (int index = 0; index < size; index++) {
                WorkflowExtension current = bucket.get(index)
                current.followedBy = size - index - 1
                int foreign = 0
                int unknown = 0
                for (int later = index + 1; later < size; later++) {
                    String otherOwner = bucket.get(later).ownerPluginKey
                    if (current.ownerPluginKey == null || otherOwner == null) {
                        unknown++
                    } else if (otherOwner != current.ownerPluginKey) {
                        foreign++
                    }
                }
                current.followedByOther = foreign
                current.followedByUnknown = unknown
                boolean postFunction = KIND_POST_FUNCTION == current.kind
                current.orderingRisk = postFunction && foreign > 0
                current.orderingStatus = !postFunction ? ORDERING_NOT_APPLICABLE :
                    (foreign > 0 ? ORDERING_YES : (unknown > 0 ? ORDERING_UNKNOWN : ORDERING_NO))
            }
        }
    }

    /* ---- module categorisation ------------------------------------------ */

    /*
     * Ordered rules, first match wins. The order is part of the contract and is
     * printed in the report footer. UI deliberately precedes REST so that
     * WebResourceModuleDescriptor - the most common module type in any plugin -
     * is not swallowed by the "resource" rule.
     */
    static final List<List<Object>> CATEGORY_RULES = [
        ["Custom Fields", ["customfield", "custom_field", "custom field", "searcher"]],
        ["Workflow", ["workflow", "validator", "condition", "postfunction", "post-function"]],
        ["JQL / Search", ["jql", "clause", "operand"]],
        ["UI", ["webitem", "websection", "webpanel", "webfragment", "webresource",
                "tabpanel", "issuetab", "issuepanel", "keyboardshortcut", "webdriver"]],
        ["REST / API", ["rest", "resource"]],
        ["HTTP / Servlet", ["servlet", "filter"]],
        ["Events / Listeners", ["listener", "event", "webhook"]],
        ["Jobs / Services", ["job", "scheduler", "service"]],
        ["Reports / Dashboards", ["gadget", "dashboard", "report"]],
        ["Permissions / Security", ["permission", "security"]],
        ["Project", ["project"]],
        ["Issue", ["issue"]]
    ]

    static String extensionCategory(String descriptorName) {
        if (descriptorName == null) {
            return "Other"
        }
        String value = descriptorName.toLowerCase(Locale.ROOT)
        for (Iterator<List<Object>> ruleIterator = CATEGORY_RULES.iterator(); ruleIterator.hasNext(); ) {
            List<Object> rule = ruleIterator.next()
            for (Iterator<String> markerIterator = ((List<String>) rule[1]).iterator(); markerIterator.hasNext(); ) {
                String marker = markerIterator.next()
                if (value.contains(marker)) {
                    return (String) rule[0]
                }
            }
        }
        return "Other"
    }

    static String resolvePluginName(Object plugin, Object i18n) {
        String descriptorName = plugin.getName()
        String i18nKey = plugin.getI18nNameKey()
        if (i18nKey != null && !i18nKey.trim().isEmpty() && i18n != null) {
            try {
                String translated = i18n.getText(i18nKey)
                if (translated != null && !translated.trim().isEmpty() && translated != i18nKey) {
                    return translated
                }
            } catch (Exception ignored) {
                /* fall through to the descriptor name */
            }
        }
        if (descriptorName != null && !descriptorName.trim().isEmpty()) {
            return descriptorName
        }
        return plugin.getKey()
    }
}

/* =============================================================================
 * DTOs
 * ========================================================================== */

class AppModuleInfo {

    String key
    String completeKey
    String name
    String category
    String descriptorName
    String descriptorClass
    String moduleClass
    Boolean enabled

    Map<String, Object> asMap() {
        return [
            key: key,
            completeKey: completeKey,
            name: name,
            category: category,
            descriptorName: descriptorName,
            descriptorClass: descriptorClass,
            moduleClass: moduleClass,
            enabled: enabled
        ] as LinkedHashMap
    }
}

class ScreenPlacementInfo {

    Long screenId
    String screenName
    Long tabId
    String tabName

    Map<String, Object> asMap() {
        return [
            screenId: screenId,
            screenName: screenName,
            tabId: tabId,
            tabName: tabName
        ] as LinkedHashMap
    }
}

class CustomFieldFootprint {

    String id
    Long numericId
    String name
    String typeKey

    /* null plus a state, never a silent zero */
    Long issuesWithValue
    String issuesWithValueState = Fp.DISABLED
    Long activeIssuesWithValue
    Long archivedIssuesWithValue
    String issueSplitState = Fp.NOT_EVALUATED

    Integer contextCount
    Boolean allProjects
    Boolean allIssueTypes

    List<String> projectKeys = new ArrayList<String>()
    List<String> issueTypes = new ArrayList<String>()
    List<ScreenPlacementInfo> screenPlacements = new ArrayList<ScreenPlacementInfo>()
    List<String> diagnostics = new ArrayList<String>()

    boolean screensMeasured = true

    /* Projects that actually reach this field through a screen scheme */
    List<String> reachProjectKeys = new ArrayList<String>()
    List<String> activeReachProjectKeys = new ArrayList<String>()
    List<String> archivedReachProjectKeys = new ArrayList<String>()
    List<String> unknownReachProjectKeys = new ArrayList<String>()
    String reachState = Fp.NOT_EVALUATED
    String reachPartitionState = Fp.NOT_EVALUATED

    int getUniqueScreenCount() {
        Set<Long> ids = new HashSet<Long>()
        for (Iterator<ScreenPlacementInfo> placementIterator = screenPlacements.iterator();
             placementIterator.hasNext(); ) {
            ScreenPlacementInfo placement = placementIterator.next()
            if (placement.screenId != null) {
                ids.add(placement.screenId)
            }
        }
        return ids.size()
    }

    Map<String, Object> asMap() {
        List<Map<String, Object>> screens = new ArrayList<Map<String, Object>>()
        for (Iterator<ScreenPlacementInfo> placementIterator = screenPlacements.iterator();
             placementIterator.hasNext(); ) {
            ScreenPlacementInfo placement = placementIterator.next()
            screens.add(placement.asMap())
        }
        return [
            id: id,
            numericId: numericId,
            name: name,
            typeKey: typeKey,
            issuesWithValue: issuesWithValue,
            issuesWithValueState: issuesWithValueState,
            activeIssuesWithValue: activeIssuesWithValue,
            archivedIssuesWithValue: archivedIssuesWithValue,
            issueSplitState: issueSplitState,
            contextCount: contextCount,
            allProjects: allProjects,
            projectKeys: projectKeys,
            allIssueTypes: allIssueTypes,
            issueTypes: issueTypes,
            screenPlacementCount: screenPlacements.size(),
            uniqueScreenCount: getUniqueScreenCount(),
            screensMeasured: screensMeasured,
            reachProjectKeys: reachProjectKeys,
            activeReachProjectKeys: activeReachProjectKeys,
            archivedReachProjectKeys: archivedReachProjectKeys,
            unknownReachProjectKeys: unknownReachProjectKeys,
            reachState: reachState,
            reachPartitionState: reachPartitionState,
            screens: screens,
            diagnostics: diagnostics
        ] as LinkedHashMap
    }
}

class WorkflowSnapshot {

    String name
    Boolean active
    String xml = ""

    /* the JiraWorkflow itself, kept untyped so this class stays Jira-free */
    Object workflow
    Map<String, Integer> tokens = new HashMap<String, Integer>()
    String blob = ""
    List<String> diagnostics = new ArrayList<String>()

    boolean isScannable() {
        return xml != null && !xml.isEmpty()
    }
}

class WorkflowReference {

    String name
    Boolean active

    int keyReferences
    Integer classReferences
    int references

    String detection
    List<String> matchingModuleClasses = new ArrayList<String>()

    /* Blast radius: which projects run through this workflow, and how many issues */
    List<String> projectKeys = new ArrayList<String>()
    List<String> activeProjectKeys = new ArrayList<String>()
    List<String> archivedProjectKeys = new ArrayList<String>()
    List<String> unknownProjectKeys = new ArrayList<String>()
    Long issueCount
    Long activeIssueCount
    Long archivedIssueCount
    String reachState = Fp.NOT_EVALUATED
    String reachPartitionState = Fp.NOT_EVALUATED

    Map<String, Object> asMap() {
        return [
            name: name,
            active: active,
            references: references,
            keyReferences: keyReferences,
            classReferences: classReferences,
            detection: detection,
            matchingModuleClasses: matchingModuleClasses,
            projectKeys: projectKeys,
            activeProjectKeys: activeProjectKeys,
            archivedProjectKeys: archivedProjectKeys,
            unknownProjectKeys: unknownProjectKeys,
            issueCount: issueCount,
            activeIssueCount: activeIssueCount,
            archivedIssueCount: archivedIssueCount,
            reachState: reachState,
            reachPartitionState: reachPartitionState
        ] as LinkedHashMap
    }
}

/*
 * One extension point an app contributes to a workflow: a post function, a
 * condition, a validator or a pre function, pinned to the transition it sits in
 * and to its index inside that chain.
 *
 * "Workflow X references app Y" was the old answer, and it cannot support a
 * migration decision. This is the answer that can: which transition, what kind
 * of extension point, which module of the app, and what runs behind it.
 */
class WorkflowExtension {

    String workflowName
    Boolean workflowActive

    /* Transition, Global, Initial, Common, Step or Workflow */
    String scope
    Integer transitionId
    String transitionName

    String kind
    String chain
    int position
    int chainLength

    String type
    String className
    String fullModuleKey
    String moduleKey
    String moduleKeySource
    String ownerPluginKey
    String attribution

    /* argument values other than class.name and full.module.key */
    List<String> identity = new ArrayList<String>()

    /* entries behind this one in the same chain, how many are proven foreign, how many unknown */
    int followedBy
    int followedByOther
    int followedByUnknown
    boolean orderingRisk
    String orderingStatus

    /* set when no owner could be proven: why, and who could still be behind it */
    String openReason
    List<String> openCandidates = new ArrayList<String>()
    List<String> openDisabledCandidates = new ArrayList<String>()

    Map<String, Object> asMap() {
        return [
            workflow: workflowName,
            workflowActive: workflowActive,
            scope: scope,
            transitionId: transitionId,
            transition: transitionName,
            kind: kind,
            chain: chain,
            position: position,
            chainLength: chainLength,
            type: type,
            className: className,
            fullModuleKey: fullModuleKey,
            ownerPluginKey: ownerPluginKey,
            moduleKey: moduleKey,
            moduleKeySource: moduleKeySource,
            attribution: attribution,
            followedBy: followedBy,
            followedByOther: followedByOther,
            followedByUnknown: followedByUnknown,
            orderingRisk: orderingRisk,
            orderingStatus: orderingStatus
        ] as LinkedHashMap
    }
}

/*
 * One registered workflow module as far as it could be read. Enablement and class are
 * separate facts: either can be missing without saying anything about the other.
 */
class WorkflowModuleRead {

    String pluginKey
    String moduleKey
    String completeKey
    Boolean enabled
    String className

    /* set when the class getter threw, as opposed to answering null */
    String failure

    /* Only a proven disabled module with a getter that answered may stay out of a contest. */
    boolean competesForClass() {
        return className == null && (failure != null || enabled != Boolean.FALSE)
    }

    List<String> codes() {
        List<String> codes = new ArrayList<String>()
        if (enabled == null) {
            codes.add(Fp.MODULE_ENABLEMENT_UNAVAILABLE)
        }
        if (failure != null) {
            codes.add(Fp.MODULE_IMPLEMENTATION_READ_FAILED)
        } else if (className == null) {
            codes.add(enabled == null ? Fp.MODULE_CLASS_UNAVAILABLE_ENABLEMENT_UNKNOWN :
                (enabled ? Fp.ENABLED_MODULE_CLASS_UNAVAILABLE : Fp.DISABLED_MODULE_CLASS_UNAVAILABLE))
        }
        return codes
    }
}

class ProjectPartition {
    List<String> activeKeys = new ArrayList<String>()
    List<String> archivedKeys = new ArrayList<String>()
    List<String> unknownKeys = new ArrayList<String>()

    static ProjectPartition split(Collection<String> projectKeys,
                                  Set<String> activeInventory,
                                  Set<String> archivedInventory) {
        Set<String> active = new TreeSet<String>()
        Set<String> archived = new TreeSet<String>()
        Set<String> unknown = new TreeSet<String>()
        if (projectKeys != null) {
            for (Iterator<String> keyIterator = projectKeys.iterator(); keyIterator.hasNext(); ) {
                String key = keyIterator.next()
                if (key == null) {
                    continue
                }
                boolean isActive = activeInventory != null && activeInventory.contains(key)
                boolean isArchived = archivedInventory != null && archivedInventory.contains(key)
                if (isActive && !isArchived) {
                    active.add(key)
                } else if (isArchived && !isActive) {
                    archived.add(key)
                } else {
                    unknown.add(key)
                }
            }
        }
        ProjectPartition result = new ProjectPartition()
        result.activeKeys.addAll(active)
        result.archivedKeys.addAll(archived)
        result.unknownKeys.addAll(unknown)
        return result
    }

    boolean complete() {
        return unknownKeys.isEmpty()
    }
}

class IssueTotals {
    Long total
    Long active
    Long archived
    String state = Fp.ERROR

    static IssueTotals split(Long total, Long archived, boolean complete) {
        IssueTotals result = new IssueTotals(total: total, archived: archived)
        if (!complete || total == null || archived == null || archived.longValue() < 0L) {
            return result
        }
        long active = total.longValue() - archived.longValue()
        if (active < 0L) {
            return result
        }
        result.active = Long.valueOf(active)
        result.state = Fp.MEASURED
        return result
    }
}

/* =============================================================================
 * Impact model
 * ========================================================================== */
