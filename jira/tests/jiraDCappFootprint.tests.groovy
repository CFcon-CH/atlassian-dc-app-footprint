
/* ===========================================================================
 * Offline harness for the Jira-free parts of jiraDCappFootprint.groovy.
 * The class definitions are prepended verbatim from the real file.
 * ======================================================================== */

int passed = 0
int failed = 0
List<String> failures = []

def check = { String name, Object actual, Object expected ->
    if (actual == expected) {
        passed++
    } else {
        failed++
        failures << (name + "\n     expected: " + expected + "\n     actual  : " + actual)
    }
}

def ok = { String name, boolean condition ->
    if (condition) {
        passed++
    } else {
        failed++
        failures << name
    }
}

/* ---- Plugin names and module landscape ----------------------------------- */

class FootprintPluginNameFixture {
    String name
    String i18nNameKey
    String key = "org.example.plugin"
}

class FootprintNameTranslations {
    final List<String> requested = []
    String translation
    boolean unavailable

    String getText(String key) {
        requested.add(key)
        if (unavailable) {
            throw new IllegalStateException("translation service unavailable")
        }
        return translation
    }
}

class JiraPresentationCases {
    static void pluginNames(Closure check) {
        String key = "plugin.display.name"
        FootprintPluginNameFixture plugin = new FootprintPluginNameFixture(name: "Descriptor name", i18nNameKey: key)
        FootprintNameTranslations i18n = new FootprintNameTranslations(translation: "Localised name")
        check.call("a real translation wins over the descriptor", Fp.resolvePluginName(plugin, i18n), "Localised name")
        check.call("translation uses the plugin's i18n key", i18n.requested, [key])
        for (String unusable : [null, " \t ", key]) {
            i18n.translation = unusable
            check.call("unusable translation ${unusable?.inspect()} keeps the descriptor".toString(),
                Fp.resolvePluginName(plugin, i18n), "Descriptor name")
        }
        i18n.unavailable = true
        check.call("a translation service failure keeps the descriptor", Fp.resolvePluginName(plugin, i18n), "Descriptor name")
        check.call("a plugin key with no i18n service keeps the descriptor", Fp.resolvePluginName(plugin, null), "Descriptor name")
        i18n.requested.clear()
        for (String unusableKey : [null, " \t "]) {
            plugin.i18nNameKey = unusableKey
            check.call("missing translation key ${unusableKey?.inspect()} keeps the descriptor".toString(),
                Fp.resolvePluginName(plugin, i18n), "Descriptor name")
        }
        check.call("missing keys never call the translation service", i18n.requested, [])
        for (String unusableName : [null, " \t "]) {
            plugin.name = unusableName
            check.call("missing descriptor ${unusableName?.inspect()} falls back to the plugin key".toString(),
                Fp.resolvePluginName(plugin, i18n), plugin.key)
        }
    }

    static void moduleLandscape(Closure check, Closure ok) {
        Map<String, Integer> types = ["omega": 5, "Beta <API>": 5, "Z top": 6]
        int cap = PageExport.MAX_MODULE_TYPES
        for (int i = 0; i < cap; i++) {
            types.put(String.format(Locale.ROOT, "Other %03d", i), 1)
        }
        Map<String, Object> first = [categories: ["Workflow": 3, "UI": 2], moduleTypes: types]
        Map<String, Object> second = [categories: ["UI": 2]]
        String html = PageExport.renderModules([first, second], Locale.ROOT)
        int ui = html.indexOf("<td><p>UI</p></td><td><p>4</p></td>")
        int workflow = html.indexOf("<td><p>Workflow</p></td><td><p>3</p></td>")
        ok.call("category counts fold across apps and rank by count", ui >= 0 && workflow > ui)
        int top = html.indexOf("<td><p>Z top</p></td><td><p>6</p></td>")
        int beta = html.indexOf("<td><p>Beta &lt;API&gt;</p></td><td><p>5</p></td>")
        int omega = html.indexOf("<td><p>omega</p></td><td><p>5</p></td>")
        ok.call("types rank by count, then case-insensitive name, with labels escaped", top >= 0 && beta > top && omega > beta)
        check.call("module type table retains exactly the documented maximum rows",
            html.substring(html.indexOf("<th><p>Module Type</p></th>")).count("<tr>"), cap)
        ok.call("cap drops the lowest ranked type", !html.contains(String.format(Locale.ROOT, "Other %03d", cap - 1)))
        Map<String, Object> oneType = [moduleTypes: ["Only type": 1]]
        String small = PageExport.renderModules([oneType], Locale.ROOT)
        ok.call("a short type table displays every row with no category table",
            small.contains("<td><p>Only type</p></td><td><p>1</p></td>") && !small.contains("<th><p>Module Category</p></th>"))
        Map<String, Object> categoryOnly = [categories: ["Workflow": 3]]
        String foldedOnly = PageExport.renderModules([categoryOnly], Locale.ROOT)
        ok.call("a category-only payload publishes the count without an empty module-type table",
            foldedOnly.contains("<td><p>Workflow</p></td><td><p>3</p></td>") &&
            !foldedOnly.contains("<th><p>Module Type</p></th>"))
        check.call("no module counts means no landscape section", PageExport.renderModules([[:]], Locale.ROOT), "")

        Map<String, Object> importedCounts = [moduleTypes: ['   ': 900, 'Unavailable': 'not counted']]
        String imported = PageExport.renderModules([importedCounts], Locale.ROOT)
        check.call("blank type names do not create a landscape row",
            imported.substring(imported.indexOf("<th><p>Module Type</p></th>")).count("<tr>"), 1)
        ok.call("a non-numeric type count does not abort the report",
            imported.contains("<td><p>Unavailable</p></td><td><p>0</p></td>"))
    }
}

JiraPresentationCases.pluginNames(check)
JiraPresentationCases.moduleLandscape(check, ok)

/* ---- Export boundary: provider errors and older figure encodings --------- */

check("export error keeps the exception type and trims its provider message",
    PageExport.errorDetail(new java.io.IOException("  application link unavailable \t")),
    "IOException: application link unavailable")
check("export error does not add an empty message suffix",
    PageExport.errorDetail(new java.io.IOException(" \t ")), "IOException")
check("export error without a provider message still names the exception",
    PageExport.errorDetail(new java.io.IOException()), "IOException")

Map<String, Object> exportLegacySummary = [apps: " 17 ", observations: "not reported"]
String exportLegacyStorage = PageExport.render([summary: exportLegacySummary], new DecisionRead(), Locale.US).storage
ok("export renders a numeric string as a report count",
    exportLegacyStorage.contains("<td><p>Apps in report</p></td><td><p>17</p></td>"))
ok("export keeps rendering when an optional figure is not numeric",
    exportLegacyStorage.contains("<td><p>Observations</p></td><td><p>0</p></td>"))

/* ---- 1. html escaping ---------------------------------------------------- */

check("html null", Fp.html(null), "")
check("html plain", Fp.html("abc"), "abc")
check("html all", Fp.html("<a href=\"x\">&'</a>"),
    "&lt;a href=&quot;x&quot;&gt;&amp;&#39;&lt;/a&gt;")
check("html ampersand first", Fp.html("&lt;"), "&amp;lt;")
check("html number", Fp.html(42), "42")

/* ---- Decision read-back from Confluence storage ---------------------------- */

class DecisionCellFault extends ExpandoMetaClass {
    DecisionCellFault(Closure replacement) {
        super(PageExportPolicy, false, true)
        registerStaticMethod('cellsOf', replacement)
        initialize()
    }
}

class JiraDecisionReadCases {
    private static final String PAGE = "<p>cfcon-app-footprint-export/1</p>"
    private static final String HEADER = "<tr><th>Notes</th><th><p>dEcIsIoN</p></th><th><span>app&nbsp;key</span></th></tr>"

    static void run(Closure check, Closure ok) {
        String note = '<p><strong>KEEP</strong> &amp; revisit</p>'
        // Before the first export there is no Confluence page to read. This
        // must allow creation without treating a failed read as an empty one.
        DecisionRead firstExport = new DecisionRead()
        ok.call('a first export with no existing page allows writing', firstExport.isWriteAllowed())
        check.call('a first export has no administrator decisions to carry', firstExport.decisions, [:])
        String macro = '<ac:structured-macro ac:name="status"><ac:parameter ac:name="title">Review</ac:parameter></ac:structured-macro>'
        String seed = '<p>' + PageExport.DECISION_SEED.replace(' ac:name="status"', ' ac:macro-id="sample" ac:name="status"') + '</p>'
        String appended = '<p><strong>KEEP</strong></p>' + macro
        String ordinary = row(note, 'example.one')
        String orphan = row(macro, 'example.&lt;orphan&gt;')
        String ignored = table('<tr><th>App Key</th><th>Notes</th></tr><tr><td>irrelevant</td><td>Ignore</td></tr>')
        DecisionRead parsed = PageExport.parseDecisions(PAGE + table('') + ignored + table(HEADER + ordinary +
            '<tr></tr>' + row('<p>&#160;<br/></p>', 'example.blank') + row(seed, 'example.seed') +
            row('<p>unowned</p>', '&nbsp;') + '<tr><td>Placeholder</td><td/><td>example.empty</td></tr>') +
            table('<tr><th>App Key</th><th>Decision</th></tr><tr><td>example.&lt;orphan&gt;</td><td>' + macro + '</td></tr>'))
        check.call('decision reader accepts named columns in either order', parsed.outcome, DecisionRead.PARSED)
        ok.call('a complete read allows writing', parsed.isWriteAllowed())
        check.call('both tables retain just the usable original decision markup',
            parsed.decisions, ['example.one': note, 'example.<orphan>': macro])
        check.call('decision count is reported without exposing the notes', parsed.asMap().get('decisions'), 2)
        DecisionRead thenMacro = PageExport.parseDecisions(PAGE + table(HEADER + row(appended, 'example.multi-block')))
        check.call('a paragraph followed by a status macro is kept as one decision',
            thenMacro.decisions, ['example.multi-block': appended])

        expectFailure(check, ok, 'empty body', null, 'empty body')
        expectFailure(check, ok, 'whitespace body', '  \n ', 'empty body')
        expectFailure(check, ok, 'foreign page with a plausible table', table(HEADER + ordinary), 'does not carry the export marker')
        expectFailure(check, ok, 'only unrelated tables', PAGE + ignored, 'No table with the columns')
        expectFailure(check, ok, 'short row after a good row', PAGE + table(HEADER + ordinary + '<tr><td>changed</td></tr>'),
            '2 of a decision table carries 1 cell(s) where 3 are needed')
        expectFailure(check, ok, 'duplicate between tables', PAGE + table(HEADER + ordinary + orphan) + table(HEADER + ordinary),
            'example.one" carries more than one decision')
        unexpectedCellFailure(check, ok, ordinary, orphan)
    }

    private static void unexpectedCellFailure(Closure check, Closure ok, String ordinary, String orphan) {
        String storage = PAGE + table(HEADER + ordinary + orphan)
        def registry = GroovySystem.metaClassRegistry
        MetaClass original = registry.getMetaClass(PageExportPolicy)
        MetaMethod cells = original.getStaticMetaMethod('cellsOf', [String] as Class[])
        DecisionCellFault fault = new DecisionCellFault({ String html ->
            if (html.contains('example.&lt;orphan&gt;')) {
                throw new AssertionError((Object) 'decision cell unavailable')
            }
            cells.invoke(null, [html] as Object[])
        })
        registry.setMetaClass(PageExportPolicy, fault)
        try {
            DecisionRead refused = PageExport.parseDecisions(storage)
            check.call('an unexpected error after the first note fails the entire read', refused.outcome, DecisionRead.FAILED)
            ok.call('a partially decoded read never allows a write', !refused.isWriteAllowed())
            check.call('the failed read discards every partially decoded note', refused.decisions, [:])
            check.call('the unexpected error retains the no-write diagnostic', refused.reason,
                'The decision read failed (AssertionError: decision cell unavailable); nothing is written.')
        } finally {
            registry.setMetaClass(PageExportPolicy, original)
        }
        check.call('the same storage parses when cell processing succeeds',
            PageExport.parseDecisions(storage).decisions.keySet().toList(), ['example.one', 'example.<orphan>'])
    }

    private static String row(String decision, String key) {
        return '<tr><td>Notes</td><td>' + decision + '</td><td>' + key + '</td></tr>'
    }

    private static String table(String rows) {
        return '<table><tbody>' + rows + '</tbody></table>'
    }

    private static void expectFailure(Closure check, Closure ok, String scenario, String body, String detail) {
        DecisionRead failed = PageExport.parseDecisions(body)
        check.call(scenario + ' fails the read', failed.outcome, DecisionRead.FAILED)
        ok.call(scenario + ' refuses to write', !failed.isWriteAllowed())
        check.call(scenario + ' leaves no partial decisions', failed.decisions, [:])
        ok.call(scenario + ' explains the reason', failed.reason != null && failed.reason.contains(detail))
    }
}

JiraDecisionReadCases.run(check, ok)

// An untouched placeholder is ignored, but changing only its colour is a decision.
String editorSeed = PageExport.DECISION_SEED.replace('><ac:parameter', '>\n<ac:parameter')
String editedSeed = editorSeed.replace('>Grey<', '>Green<')
String seedTable = '<p>cfcon-app-footprint-export/1</p><table><tbody>' +
    '<tr><th>App Key</th><th>Decision</th></tr>' +
    '<tr><td>example.untouched</td><td>' + editorSeed + '</td></tr>' +
    '<tr><td>example.edited</td><td>' + editedSeed + '</td></tr></tbody></table>'
DecisionRead seedRead = PageExport.parseDecisions(seedTable)
check('editor whitespace does not turn the placeholder into a decision', seedRead.outcome, DecisionRead.PARSED)
check('changing only the placeholder colour retains the original editor markup',
    seedRead.decisions, ['example.edited': editedSeed])

/* Check that the published storage is itself a usable source for the next export. */
class JiraDecisionCarryOverCases {
    static void run(Closure check, Closure ok) {
        String keptKey = 'example.installed'
        String missingKey = 'example.&retired'
        String keptNote = '<p><strong>KEEP</strong> &amp; revisit</p>'
        String missingNote = '<p><em>Review after migration</em></p>'
        Map<String, String> decisions = [(keptKey): keptNote, (missingKey): missingNote]
        DecisionRead previous = PageExport.parseDecisions(
            '<p>cfcon-app-footprint-export/1</p><table><tbody><tr><th>App Key</th><th>Decision</th></tr>' +
            '<tr><td>example.installed</td><td>' + keptNote + '</td></tr>' +
            '<tr><td>example.&amp;retired</td><td>' + missingNote + '</td></tr></tbody></table>')
        check.call('previous page has both decisions', previous.decisions, decisions)

        Map<String, Object> installed = [pluginKey: keptKey, enabled: false, state: 'UNRESOLVED',
                                        systemProvided: true, detected: false, diagnostics: 2]
        Map<String, Object> fresh = [pluginKey: 'example.new', enabled: true, detected: true]
        Map<String, Object> unkeyed = [displayName: 'Unkeyed inventory entry']
        Map<String, Object> payload = [apps: [installed, fresh, unkeyed]]
        ExportOutcome absent = PageExport.render(payload, previous, Locale.US)
        check.call('only the installed decision is counted as carried', absent.decisionsCarried, 1)
        check.call('the missing app is reported as an orphan', absent.orphanKeys, [missingKey])
        ok.call('the carry-over warning counts one missing decision out of two',
            absent.warnings.size() == 1 && absent.warnings.get(0).contains('1 of 2 decision(s)') &&
            absent.storage.contains('Carry-over warning:'))
        ok.call('orphan table keeps the escaped key and original decision markup together',
            absent.storage.contains('<td><p>example.&amp;retired</p></td><td>' + missingNote + '</td>'))
        ok.call('the identified app has a status cell separate from its notes and decision',
            absent.storage.contains('<td><p>Disabled (state UNRESOLVED)</p></td>' +
                '<td><p>System provided, No detectable footprint, Suppressed read errors 2</p></td>' +
                '<td>' + keptNote + '</td>'))
        ok.call('an unkeyed inventory entry is not a decision row', !absent.storage.contains('Unkeyed inventory entry'))

        DecisionRead next = PageExport.parseDecisions(absent.storage)
        check.call('the next export reads both original decisions but no default seed', next.decisions, decisions)
        Map<String, Object> returned = [pluginKey: missingKey, enabled: true, detected: true]
        Map<String, Object> restoredPayload = [apps: [installed, fresh, returned]]
        ExportOutcome restored = PageExport.render(restoredPayload, next, Locale.US)
        check.call('both decisions are carried once the missing app returns', restored.decisionsCarried, 2)
        ok.call('the orphan section and warning disappear when all decisions match',
            restored.orphanKeys.isEmpty() && restored.warnings.isEmpty() &&
            !restored.storage.contains('Decisions Without a Matching App') &&
            !restored.storage.contains('Carry-over warning:'))
        check.call('the reattached decision still round-trips unchanged',
            PageExport.parseDecisions(restored.storage).decisions, decisions)
    }
}

JiraDecisionCarryOverCases.run(check, ok)

/* ---- Published reports tolerate sparse and older JSON fields -------------- */
class JiraSparseExportCases {
    static void run(Closure check, Closure ok) {
        String withoutApps = PageExport.render([instance: [title: "  "], options: "old format"],
            new DecisionRead(), Locale.US).storage
        ok.call("a blank instance title uses the display placeholder, not an empty cell",
            withoutApps.contains(row("Instance", "\u2014")))
        ok.call("missing options leave archived association figures out of the report",
            !withoutApps.contains("Issue Associations - Active / Archived"))
        DecisionRead emptyRead = PageExport.parseDecisions(withoutApps)
        check.call("a sparse report still produces a readable, empty decision table", emptyRead.decisions, [:])
        ok.call("that empty decision table is conclusive", emptyRead.isWriteAllowed())

        Map<String, Object> legacy = [pluginKey: "example.legacy", displayName: " \t ",
            enabled: " TrUe ", systemProvided: "false", detected: true, issueSplitState: "notApplicable",
            categories: ["Workflow": 2, " ": 99], moduleTypes: ["Unknown count": "omitted"]]
        Map<String, Object> disabled = [pluginKey: "example.disabled", enabled: "no", detected: true,
            categories: ["Workflow": 3]]
        Map<String, Object> options = [includeArchived: " TRUE ", includeReach: "false"]
        String storage = PageExport.render([apps: [null, "ignored record", legacy, disabled], options: options],
            new DecisionRead(), Locale.US).storage
        ok.call("mixed app arrays still render the valid app with its key as fallback name",
            storage.contains("<td><p>example.legacy</p></td><td><p>example.legacy</p></td>"))
        ok.call("boolean strings preserve enabled and disabled statuses without adding false annotations",
            storage.contains("<td><p>Enabled</p></td><td><p>\u2014</p></td>") &&
            storage.contains("<td><p>Disabled</p></td><td><p>\u2014</p></td>"))
        ok.call("legacy archived toggle enables the split and unavailable associations do not become zero",
            storage.contains("<th><p>Issue Associations - Active / Archived</p></th>") &&
            storage.contains("<td><p>\u2014 / \u2014</p></td>"))
        ok.call("folded module counts sum known categories and omit whitespace-only names",
            storage.contains(row("Workflow", "5")) && !storage.contains(row(" ", "99")))
        ok.call("an older non-numeric module count renders as zero", storage.contains(row("Unknown count", "0")))
        ok.call("only map-shaped app records reach the published report", !storage.contains("ignored record"))
        check.call("default decisions in the recovered app rows are not administrator decisions",
            PageExport.parseDecisions(storage).decisions, [:])
    }

    private static String row(String label, String value) {
        return "<tr><td><p>" + label + "</p></td><td><p>" + value + "</p></td></tr>"
    }
}

JiraSparseExportCases.run(check, ok)

/* ---- 2. number formatting ------------------------------------------------ */

check("number null", Fp.number(null, Locale.GERMANY), Fp.NA)
check("an absent formatting locale uses English thousands separators", Fp.number(1234567L, null), "1,234,567")
check("number de", Fp.number(1234567L, Locale.GERMANY), "1.234.567")
check("number en", Fp.number(1234567L, Locale.ENGLISH), "1,234,567")
check("number int", Fp.number(0, Locale.ENGLISH), "0")

/* ---- 3. csv quoting ------------------------------------------------------ */

check("csv null", Fp.csv(null), "\"\"")
check("csv quote", Fp.csv("say \"hi\", ok"), "\"say \"\"hi\"\", ok\"")

/* ---- 4. parameters ------------------------------------------------------- */

class FakeParams {
    Map<String, String> values = [:]
    Object getFirst(String name) { return values.get(name) }
}

FakeParams params = new FakeParams()
params.values = [flag: "TRUE", off: "0", junk: "maybe", blank: "   ", n: "500", neg: "-5"]

check("boolean true", Fp.booleanParam(params, "flag", false), true)
check("boolean zero", Fp.booleanParam(params, "off", true), false)
check("boolean junk keeps default", Fp.booleanParam(params, "junk", true), true)
check("boolean missing", Fp.booleanParam(params, "nope", true), true)
check("boolean blank keeps default", Fp.booleanParam(params, "blank", true), true)
check("string default", Fp.stringParam(params, "nope", "html"), "html")
check("string trims", Fp.stringParam(params, "n", "x"), "500")
check("long parse", Fp.longParam(params, "n", 1L), 500L)
check("long negative keeps default", Fp.longParam(params, "neg", 7L), 7L)
check("long junk keeps default", Fp.longParam(params, "junk", 9L), 9L)
check("omitting the issue-count budget retains the caller's default",
    Fp.longParam(params, "issueBudgetMs", 73000L), 73000L)
check("an explicitly zero issue-count budget is not replaced by the default",
    Fp.longParam(new FakeParams(values: [issueBudgetMs: "0"]), "issueBudgetMs", 73000L), 0L)
check("null params", Fp.stringParam(null, "x", "d"), "d")

/* ---- 5. link building ---------------------------------------------------- */

Map<String, Object> base = [format: null, includeSystem: "true", includeDrafts: null] as LinkedHashMap
check("link keeps set values", Fp.link(base, null), "?includeSystem=true")
check("link override adds", Fp.link(base, [format: "json"]), "?format=json&includeSystem=true")
check("link override removes", Fp.link(base, [includeSystem: null]), "?")
check("link encodes", Fp.link([q: "a b&c"] as LinkedHashMap, null), "?q=a+b%26c")
check("link skips a removed option without dropping the remaining options",
    Fp.link([first: "a", removed: "old", last: "b"], [removed: null]), "?first=a&last=b")

/* ---- 6. category heuristic ----------------------------------------------- */

Map<String, String> categoryCases = [
    "WebResourceModuleDescriptor": "UI",
    "WebResourceTransformerModuleDescriptor": "UI",
    "WebItemModuleDescriptor": "UI",
    "IssueTabPanelModuleDescriptor": "UI",
    "ProjectTabPanelModuleDescriptor": "UI",
    "RestModuleDescriptor": "REST / API",
    "ResourceDescriptor": "REST / API",
    "CustomFieldTypeModuleDescriptor": "Custom Fields",
    "CustomFieldSearcherModuleDescriptor": "Custom Fields",
    "WorkflowConditionModuleDescriptor": "Workflow",
    "WorkflowPostFunctionModuleDescriptor": "Workflow",
    "JqlFunctionModuleDescriptor": "JQL / Search",
    "ServletModuleDescriptor": "HTTP / Servlet",
    "ServletFilterModuleDescriptor": "HTTP / Servlet",
    "EventListenerModuleDescriptor": "Events / Listeners",
    "ScheduledJobModuleDescriptor": "Jobs / Services",
    "GadgetModuleDescriptor": "Reports / Dashboards",
    "ReportModuleDescriptor": "Reports / Dashboards",
    "ProjectPermissionModuleDescriptor": "Permissions / Security",
    "ProjectRoleModuleDescriptor": "Project",
    "IssueOperationModuleDescriptor": "Issue",
    "ComponentImportModuleDescriptor": "Other",
    "SomethingElse": "Other"
]
categoryCases.each { descriptor, expected ->
    check("category " + descriptor, Fp.extensionCategory(descriptor), expected)
}
check("category null", Fp.extensionCategory(null), "Other")

/* the regression this fixes: WebResource must not land in REST / API */
ok("regression WebResource not REST", Fp.extensionCategory("WebResourceModuleDescriptor") != "REST / API")

/* ---- 7. tokenizer equivalence -------------------------------------------- */

Random random = new Random(20260821L)
List<String> alphabet = ["com", "atlassian", "jira", "plugin", "onresolve", "workflow",
                         "Function", "Condition", "a", "ab", "abab", "x-y", "z_1", "Q\$inner"]

String randomToken(Random rnd, List<String> parts) {
    int pieces = 1 + rnd.nextInt(4)
    StringBuilder sb = new StringBuilder()
    for (int i = 0; i < pieces; i++) {
        if (i > 0) {
            sb.append(".")
        }
        sb.append(parts.get(rnd.nextInt(parts.size())))
    }
    return sb.toString()
}

int equivalenceCases = 0
for (int round = 0; round < 400; round++) {

    StringBuilder xml = new StringBuilder("<workflow>")
    List<String> used = []
    int elements = 5 + random.nextInt(40)
    for (int i = 0; i < elements; i++) {
        String token = randomToken(random, alphabet)
        used << token
        xml.append("<arg name=\"class.name\">").append(token).append("</arg>\n")
        if (random.nextInt(4) == 0) {
            xml.append("<!-- ").append(token).append(" mentioned twice -->\n")
        }
    }
    xml.append("</workflow>")
    String text = xml.toString()

    Map<String, Integer> tokens = Fp.tokenize(text)
    String blob = Fp.blob(tokens)

    List<String> needles = []
    needles.addAll(used.unique().take(12))
    needles << randomToken(random, alphabet)
    needles << "com.atlassian"
    needles << "abab"
    needles << "aaaa"
    needles << "a"
    needles << "arg name"
    needles << "class.name"
    needles << "<arg"
    needles << ""
    needles << "Q\$inner"

    for (String needle : needles) {
        int naive = Fp.occurrences(text, needle)
        int fast = Fp.countIn(tokens, blob, text, needle)
        equivalenceCases++
        if (naive != fast) {
            failed++
            failures << ("tokenizer mismatch for needle '" + needle + "': naive=" + naive + " fast=" + fast)
            break
        }
    }
}
passed++
println "tokenizer equivalence cases: " + equivalenceCases

/* explicit self-overlap check */
check("overlap naive", Fp.occurrences("abababab", "abab"), 2)
Map<String, Integer> ovTokens = Fp.tokenize("abababab")
check("overlap fast", Fp.countIn(ovTokens, Fp.blob(ovTokens), "abababab", "abab"), 2)

/* needle with a non-token character falls back to the raw scan */
String mixed = "aaa:bbb aaa:bbb"
Map<String, Integer> mixedTokens = Fp.tokenize(mixed)
check("non-token needle", Fp.countIn(mixedTokens, Fp.blob(mixedTokens), mixed, "aaa:bbb"),
    Fp.occurrences(mixed, "aaa:bbb"))

/* short needle falls back to the raw scan */
check("short needle", Fp.countIn(mixedTokens, Fp.blob(mixedTokens), mixed, "aa"),
    Fp.occurrences(mixed, "aa"))

check("tokenSafe key", Fp.tokenSafe("com.onresolve.jira.groovy.groovyrunner"), true)
check("tokenSafe colon", Fp.tokenSafe("com.foo:bar"), false)
check("tokenSafe empty", Fp.tokenSafe(""), false)
ok("null custom-field value is absent", !Fp.hasValue(null))
ok("empty custom-field string is absent", !Fp.hasValue(""))
ok("empty custom-field collection is absent", !Fp.hasValue(Collections.emptyList()))
ok("a multi-select field with a stored entry counts even when its value is false", Fp.hasValue([false]))
ok("a custom-field map needs an entry", !Fp.hasValue(Collections.emptyMap()))
ok("a custom-field map with an entry is present", Fp.hasValue([selected: false]))
ok("an empty primitive array is absent", !Fp.hasValue(new int[0]))
ok("a primitive array containing zero is present", Fp.hasValue(new int[1]))
ok("numeric zero remains a custom-field value", Fp.hasValue(Integer.valueOf(0)))
ok("boolean false remains a custom-field value", Fp.hasValue(Boolean.FALSE))
ok("non-empty custom-field value is present", Fp.hasValue("value"))
check("measured machine output keeps its value",
    Fp.measuredValue(Fp.MEASURED, Long.valueOf(7L)), Long.valueOf(7L))
check("disabled machine output does not invent zero",
    Fp.measuredValue(Fp.DISABLED, Long.valueOf(0L)), null)
check("partial machine output does not publish a lower bound as complete",
    Fp.measuredValue("partial", Long.valueOf(3L)), null)
check("failed machine output does not invent zero",
    Fp.measuredValue(Fp.ERROR, Long.valueOf(0L)), null)
check("CSV keeps a measured zero", Fp.csvMeasurement(Fp.MEASURED, 0L), "0")
check("CSV omits an absent measurement", Fp.csvMeasurement(Fp.MEASURED, null), "")
check("CSV does not present a partial result as a measured count", Fp.csvMeasurement(Fp.PARTIAL, 3L), "")

/* A budget note belongs in the report but must not be counted as a read error. */
List<String> measurementNotes = new ArrayList<String>()
List<String> measurementObservations = new ArrayList<String>()
Fp.observe(null, measurementObservations, "No report sink")
Fp.observe(measurementNotes, measurementObservations, null)
check("missing sink or note does not record an observation", measurementObservations, Collections.emptyList())
check("missing note does not add a report entry", measurementNotes, Collections.emptyList())
Fp.note(measurementNotes, "Field inventory", new IllegalStateException("read interrupted"))
Fp.observe(measurementNotes, measurementObservations, "Issue count budget exhausted")
check("report notes contain the failure and the budget observation",
    measurementNotes, ["Field inventory -> IllegalStateException: read interrupted", "Issue count budget exhausted"])
check("only the failure counts as a read error", Fp.readErrorsOf(measurementNotes, measurementObservations),
    ["Field inventory -> IllegalStateException: read interrupted"])
check("absent diagnostics contain no read errors", Fp.readErrorsOf(null, measurementObservations),
    Collections.emptyList())
List<String> unclassifiedNotes = new ArrayList<String>()
Fp.observe(unclassifiedNotes, null, "Unclassified note")
check("without an observation list, preserve the note and classify it conservatively",
    Fp.readErrorsOf(unclassifiedNotes, null), ["Unclassified note"])

AppFootprint failedAssociationOutput = new AppFootprint()
failedAssociationOutput.customFields.add(new CustomFieldFootprint(
    issuesWithValueState: Fp.ERROR, issueSplitState: Fp.ERROR))
failedAssociationOutput.finish()
check("failed aggregate association state remains an error",
    PageExport.associationState(failedAssociationOutput, true), Fp.ERROR)
check("failed aggregate split state remains an error",
    PageExport.associationSplitState(failedAssociationOutput, true, true), Fp.ERROR)

/* The export distinguishes actual zeroes, lower bounds and unmeasured values. */
class JiraExportMeasurementCases {
    static void expectStorage(Closure ok, String label, AppFootprint app,
                              boolean enabled, boolean split, String expected) {
        String state = split ? PageExport.associationSplitState(app, enabled, true) :
            PageExport.associationState(app, enabled)
        Map<String, Object> summary = [associationState: state, activeAssociationState: state,
                                       issueFieldAssociations: 0L, activeIssueFieldAssociations: 0L]
        Map<String, Object> payload = [summary: summary, options: [includeArchived: split]]
        String storage = PageExport.render(payload, new DecisionRead(), Locale.US).storage
        String metric = split ? 'Issue-field associations - active' : 'Issue-field associations - all'
        ok.call(label + ' (' + metric + ') is exported as ' + expected,
            storage.contains('<tr><td><p>' + metric + '</p></td><td><p>' + expected + '</p></td></tr>'))
    }

    static void run(Closure check, Closure ok) {
        measure(check, ok, 'measured zero', [Fp.MEASURED], Fp.MEASURED, '0')
        measure(check, ok, 'incomplete lower bound', [Fp.MEASURED, Fp.BUDGET], Fp.PARTIAL, '0 *')
        measure(check, ok, 'failed read outranks an exhausted budget', [Fp.BUDGET, Fp.ERROR], Fp.ERROR, 'n/m')
        measure(check, ok, 'exhausted budget outranks unevaluated fields', [Fp.NOT_EVALUATED, Fp.BUDGET], Fp.BUDGET, 'n/m')
        measure(check, ok, 'unevaluated fields', [Fp.NOT_EVALUATED], Fp.NOT_EVALUATED, 'n/e')
        AppFootprint empty = new AppFootprint()
        expectStorage(ok, 'no fields with counting disabled', empty, false, false, 'off')
        expectStorage(ok, 'no fields with counting disabled', empty, false, true, 'off')
        check.call('a disabled archive split does not reinterpret measured totals',
            PageExport.associationSplitState(empty, true, false), Fp.DISABLED)
    }

    static void measure(Closure check, Closure ok, String label, List<String> fields,
                        String expectedState, String expectedDisplay) {
        AppFootprint sample = new AppFootprint()
        for (String state : fields) {
            sample.customFields.add(new CustomFieldFootprint(issuesWithValueState: state, issueSplitState: state))
        }
        check.call(label + ' in totals', PageExport.associationState(sample, true), expectedState)
        check.call(label + ' in the archive split', PageExport.associationSplitState(sample, true, true), expectedState)
        expectStorage(ok, label, sample, true, false, expectedDisplay)
        expectStorage(ok, label, sample, true, true, expectedDisplay)
    }
}

JiraExportMeasurementCases.run(check, ok)

/* ---- 8. aggregation ------------------------------------------------------ */

AppFootprint app = new AppFootprint()
app.pluginKey = "com.example.app"
app.displayName = "Example"

["WebResourceModuleDescriptor", "WebResourceModuleDescriptor", "RestModuleDescriptor",
 "CustomFieldTypeModuleDescriptor"].each { String descriptorName ->
    AppModuleInfo module = new AppModuleInfo()
    module.descriptorName = descriptorName
    module.category = Fp.extensionCategory(descriptorName)
    module.enabled = Boolean.TRUE
    app.modules << module
}
AppModuleInfo disabledModule = new AppModuleInfo()
disabledModule.descriptorName = "RestModuleDescriptor"
disabledModule.category = "REST / API"
disabledModule.enabled = Boolean.FALSE
app.modules << disabledModule

CustomFieldFootprint measured = new CustomFieldFootprint()
measured.name = "Measured"
measured.issuesWithValue = 100L
measured.issuesWithValueState = Fp.MEASURED
measured.activeIssuesWithValue = 100L
measured.archivedIssuesWithValue = 0L
measured.issueSplitState = Fp.MEASURED
ScreenPlacementInfo p1 = new ScreenPlacementInfo(screenId: 1L, tabId: 10L)
ScreenPlacementInfo p2 = new ScreenPlacementInfo(screenId: 1L, tabId: 11L)
ScreenPlacementInfo p3 = new ScreenPlacementInfo(screenId: 2L, tabId: 12L)
measured.screenPlacements.addAll([p1, p2, p3])

CustomFieldFootprint skipped = new CustomFieldFootprint()
skipped.name = "Skipped"
skipped.issuesWithValueState = Fp.BUDGET
skipped.diagnostics << "screen placements -> RuntimeException: boom"

app.customFields.addAll([measured, skipped])

WorkflowReference activeReference = new WorkflowReference(
    name: "WF A", active: Boolean.TRUE, keyReferences: 3, references: 3, detection: "Plugin key")
WorkflowReference inactiveReference = new WorkflowReference(
    name: "WF B", active: Boolean.FALSE, keyReferences: 0, classReferences: 2, references: 2,
    detection: "Module class")
app.workflowReferences.addAll([activeReference, inactiveReference])
app.diagnostics << "plugin state -> IllegalStateException: nope"

app.finish()

check("enabled modules", app.enabledModuleCount, 4)
check("category UI", app.categoryCounts.get("UI"), 2)
check("category REST", app.categoryCounts.get("REST / API"), 1)
check("module type order", new ArrayList<String>(app.moduleTypeCounts.keySet()),
    ["WebResourceModuleDescriptor", "CustomFieldTypeModuleDescriptor", "RestModuleDescriptor"])
check("issue associations", app.issueFieldAssociations, 100L)
ok("issue associations partial", app.issueFieldAssociationsPartial)
check("screen placements", app.screenPlacements, 3)
check("unique screens", app.uniqueScreens, 2)

({ ->
    ScreenPlacementInfo orphanTab = new ScreenPlacementInfo(tabId: 91L, tabName: "Unresolved screen")
    ScreenPlacementInfo origin = new ScreenPlacementInfo(tabId: 92L, tabName: "Main", screenId: 19L, screenName: "Edit")
    ScreenPlacementInfo sharedTab = new ScreenPlacementInfo(tabId: 93L, tabName: "Extra", screenId: 19L, screenName: "Edit")
    CustomFieldFootprint firstField = new CustomFieldFootprint(name: "First screen field")
    firstField.screenPlacements.addAll([orphanTab, origin])
    CustomFieldFootprint anotherField = new CustomFieldFootprint(name: "Second screen field")
    anotherField.screenPlacements.add(sharedTab)
    AppFootprint appWithTabs = new AppFootprint()
    appWithTabs.customFields.addAll([firstField, anotherField])
    appWithTabs.finish()
    Map<String, Object> fieldReport = firstField.asMap()
    check("a tab whose parent screen is unavailable still counts as a placement",
        fieldReport.get("screenPlacementCount"), 2)
    check("the unresolved screen must not add a distinct screen to the field",
        fieldReport.get("uniqueScreenCount"), 1)
    List<Map<String, Object>> mappedScreens = (List<Map<String, Object>>) fieldReport.get("screens")
    check("the tab name and id survive without inventing a screen id",
        [mappedScreens.get(0).get("tabName"), mappedScreens.get(0).get("tabId"), mappedScreens.get(0).get("screenId")],
        ["Unresolved screen", 91L, null])
    check("the app counts all three tabs but one unique screen across both fields",
        [appWithTabs.screenPlacements, appWithTabs.uniqueScreens], [3, 1])
}).call()
check("unique screens per field", measured.getUniqueScreenCount(), 2)
check("workflow count", app.workflowCount, 2)
check("active workflows", app.activeWorkflowCount, 1)
check("workflow references", app.workflowReferenceCount, 5)
check("footprint signals", app.footprintSignals, 2 + 2 + 3)
ok("detected", app.detected)
check("diagnostic count", app.diagnosticCount, 2)

Map<String, Object> appMap = app.asMap(false)
ok("asMap has footprint", appMap.containsKey("footprint"))
ok("asMap hides modules", !appMap.containsKey("modules"))
check("asMap partial flag", appMap.get("footprint").get("issueFieldAssociationsPartial"), true)
ok("asMap with modules", app.asMap(true).containsKey("modules"))

AppFootprint empty = new AppFootprint()
empty.finish()
ok("empty app not detected", !empty.detected)
ok("empty app not partial", !empty.issueFieldAssociationsPartial)
check("empty app signals", empty.footprintSignals, 0)

/* ---- 9. diagnostics note -------------------------------------------------- */

List<String> sink = []
Fp.note(sink, "context", new IllegalStateException("boom"))
check("note format", sink[0], "context -> IllegalStateException: boom")
Fp.note(sink, "context", null)
check("note null error", sink[1], "context -> unknown error")
Fp.note(sink, "long", new RuntimeException("x" * 400))
ok("note truncated", sink[2].length() <= 220)

/* ---- 10. reject helpers --------------------------------------------------- */

Map<String, Integer> rejectTokens = Fp.tokenize("com.vendor.product.SomeFunction and more.tokens.here")
String rejectBlob = Fp.blob(rejectTokens)
check("mayOccur present", Fp.mayOccur(rejectBlob, "com.vendor.product.SomeFunction"), true)
check("mayOccur substring", Fp.mayOccur(rejectBlob, "vendor.product"), true)
check("mayOccur absent", Fp.mayOccur(rejectBlob, "com.other.plugin.key"), false)
check("mayOccur short is inconclusive", Fp.mayOccur(rejectBlob, "zz"), true)
check("mayOccur unsafe is inconclusive", Fp.mayOccur(rejectBlob, "a:b:c"), true)
check("mayOccur empty", Fp.mayOccur(rejectBlob, ""), false)

Map<String, Integer> mergedTokens = Fp.mergeTokens([
    ["alpha.token": 2, "beta.token": 1],
    ["alpha.token": 3, "gamma.token": 5]
])
check("merge sums", mergedTokens.get("alpha.token"), 5)
check("merge keeps", mergedTokens.get("gamma.token"), 5)
check("merge size", mergedTokens.size(), 3)
check("a workflow with no indexed tokens does not discard other workflow indexes",
    Fp.mergeTokens(new LinkedList<Map<String, Integer>>([
        Fp.tokenize("com.acme.Handler"), Fp.tokenize("<x>?</x>"), Fp.tokenize("com.acme.Handler")
    ])), ["com.acme.Handler": 2])
check("a descriptor with no indexable tokens produces no search candidates",
    Fp.blob(Fp.tokenize("<x>?</x>")), "")
check("the empty candidate index does not block a short literal from the full scan",
    Fp.countIn([:], "", "<x>?</x>", "?"), 1)

/* ---- scanner boundaries: unavailable snapshots and absent candidates ------ */

({ ->
    WorkflowSnapshot noDescriptor = new WorkflowSnapshot(name: "Unavailable", xml: null)
    WorkflowSnapshot emptyDescriptor = new WorkflowSnapshot(name: "Empty", xml: "")
    WorkflowSnapshot readable = new WorkflowSnapshot(name: "Readable",
        xml: "<workflow><arg>com.acme.Handler</arg><arg>com.acme.Handler</arg></workflow>")
    ok("a missing descriptor is not scannable", !noDescriptor.isScannable())
    ok("an empty serialized descriptor is not scannable", !emptyDescriptor.isScannable())
    ok("a serialized workflow is scannable", readable.isScannable())
    check("no serialized input yields no token index", [Fp.tokenize(noDescriptor.xml), Fp.tokenize(emptyDescriptor.xml)], [[:], [:]])
    check("an unavailable index does not advertise a safe candidate", Fp.mayOccur(null, "com.acme.Handler"), false)
    check("the indexed count for an unavailable index cannot invent a reference",
        Fp.countIn([:], null, noDescriptor.xml, "com.acme.Handler"), 0)
    check("the literal fallback does not invent references when serialization failed",
        Fp.countIn([:], null, noDescriptor.xml, "acme:handler"), 0)

    Map<String, Integer> tokens = Fp.tokenize(readable.xml)
    String blob = Fp.blob(tokens)
    check("a real descriptor counts each matching handler", Fp.countIn(tokens, blob, readable.xml, "com.acme.Handler"), 2)
    check("a missing needle gives neither a scan candidate nor matches",
        [Fp.mayOccur(blob, null), Fp.countIn(tokens, blob, readable.xml, null)], [false, 0])
    check("an empty needle matches no positions even against a readable descriptor",
        Fp.countIn(tokens, blob, readable.xml, ""), 0)
    check("the reference counter also treats null and empty needles as absent",
        [Fp.occurrences(readable.xml, null), Fp.occurrences(readable.xml, "")], [0, 0])

    Fp.note(null, "Unavailable descriptor without a diagnostics sink", new IllegalStateException("unavailable"))
    List<String> scanDiagnostics = []
    Fp.note(scanDiagnostics, "Read descriptor", new java.io.IOException())
    Fp.note(scanDiagnostics, "Serialize descriptor", new IllegalArgumentException(" \t "))
    check("missing or blank provider messages report the failed action and type without a dangling suffix",
        scanDiagnostics, ["Read descriptor -> IOException", "Serialize descriptor -> IllegalArgumentException"])
}).call()

/* ---- 11. head to head: original algorithm versus three-stage lookup -------- */

int workflowCount = 100
int appCount = 100
int classesPerApp = 30

List<String> sharedVocabulary = []
for (int i = 0; i < 60; i++) {
    sharedVocabulary << ("com.atlassian.jira.workflow.function.issue.Standard" + i + "Function")
}

List<List<String>> appClasses = []
List<String> appKeys = []
for (int a = 0; a < appCount; a++) {
    appKeys << ("com.vendor" + a + ".product.plugin")
    List<String> classes = []
    for (int c = 0; c < classesPerApp; c++) {
        classes << ("com.vendor" + a + ".product.module.Handler" + c)
    }
    appClasses << classes
}

/* only the first eight apps actually appear in any descriptor */
List<String> presentStrings = []
for (int a = 0; a < 8; a++) {
    presentStrings << appKeys[a]
    presentStrings.addAll(appClasses[a].take(5))
}

List<String> workflowXmls = []
Random benchRandom = new Random(7L)
for (int w = 0; w < workflowCount; w++) {
    StringBuilder wf = new StringBuilder(140000)
    wf.append("<workflow name=\"WF").append(w).append("\">\n")
    for (int step = 0; step < 900; step++) {
        wf.append("  <step id=\"").append(step).append("\" name=\"Step ").append(step).append("\">\n")
        wf.append("    <meta name=\"jira.status.id\">").append(step % 12).append("</meta>\n")
        wf.append("    <function type=\"class\"><arg name=\"class.name\">")
        wf.append(sharedVocabulary.get(step % sharedVocabulary.size()))
        wf.append("</arg></function>\n")
        if (step % 90 == 0) {
            wf.append("    <function type=\"class\"><arg name=\"class.name\">")
            wf.append(presentStrings.get(benchRandom.nextInt(presentStrings.size())))
            wf.append("</arg></function>\n")
        }
        wf.append("  </step>\n")
    }
    wf.append("</workflow>")
    workflowXmls << wf.toString()
}

long totalXmlChars = workflowXmls.sum { it.length() }

/* baseline: exactly what version 2.1 did */
long tOld = System.nanoTime()
Map<String, Integer> baseline = [:]
for (int a = 0; a < appCount; a++) {
    int total = 0
    for (String xml : workflowXmls) {
        int keyHits = Fp.occurrences(xml, appKeys[a])
        if (keyHits > 0) {
            total += keyHits
        } else {
            for (String cls : appClasses[a]) {
                total += Fp.occurrences(xml, cls)
            }
        }
    }
    baseline.put(appKeys[a], total)
}
long oldMs = (System.nanoTime() - tOld) / 1000000L

/* version 3.0: build the index once, then reject globally, per workflow, count */
long tNew = System.nanoTime()
List<Map<String, Integer>> tokenMaps = workflowXmls.collect { Fp.tokenize(it) }
List<String> blobs = tokenMaps.collect { Fp.blob(it) }
Map<String, Integer> globalTokens = Fp.mergeTokens(tokenMaps)
String globalBlob = Fp.blob(globalTokens)
long indexMs = (System.nanoTime() - tNew) / 1000000L

Map<String, Integer> improved = [:]
for (int a = 0; a < appCount; a++) {
    int total = 0
    boolean keyPossible = Fp.mayOccur(globalBlob, appKeys[a])
    List<String> possible = appClasses[a].findAll { Fp.mayOccur(globalBlob, it) }
    if (keyPossible || !possible.isEmpty()) {
        for (int w = 0; w < workflowXmls.size(); w++) {
            int keyHits = keyPossible ?
                Fp.countIn(tokenMaps[w], blobs[w], workflowXmls[w], appKeys[a]) : 0
            if (keyHits > 0) {
                total += keyHits
            } else {
                for (String cls : possible) {
                    total += Fp.countIn(tokenMaps[w], blobs[w], workflowXmls[w], cls)
                }
            }
        }
    }
    improved.put(appKeys[a], total)
}
long newMs = (System.nanoTime() - tNew) / 1000000L

check("head to head identical results", improved, baseline)
ok("head to head found references", baseline.values().sum() > 0)

println "---------------------------------------------------------------"
println "bench  workflows=" + workflowCount + ", xml chars=" + totalXmlChars +
    ", distinct tokens global=" + globalTokens.size()
println "bench  apps=" + appCount + ", module classes per app=" + classesPerApp
println "bench  v2.1 naive scan      : " + oldMs + " ms"
println "bench  v3.0 three-stage     : " + newMs + " ms (index build " + indexMs + " ms)"
println "bench  speedup              : " + (oldMs > 0 && newMs > 0 ? String.format(Locale.ENGLISH, "%.1fx", (oldMs as double) / (newMs as double)) : "n/a")
println "bench  references found     : " + baseline.values().sum()
println "---------------------------------------------------------------"

/* ---- 12. HTTP surface counting -------------------------------------------- */

check("rest modules counted", app.restModules, 1)
check("servlet modules counted", app.servletModules, 0)

AppFootprint surface = new AppFootprint()
["RestModuleDescriptor", "ServletModuleDescriptor", "ServletFilterModuleDescriptor",
 "DownloadableWebResourceModuleDescriptor", "WebItemModuleDescriptor"].each { String name ->
    AppModuleInfo module = new AppModuleInfo()
    module.descriptorName = name
    module.category = Fp.extensionCategory(name)
    module.enabled = Boolean.TRUE
    surface.modules << module
}
AppModuleInfo disabledRest = new AppModuleInfo()
disabledRest.descriptorName = "RestModuleDescriptor"
disabledRest.enabled = Boolean.FALSE
surface.modules << disabledRest
surface.finish()

check("rest surface", surface.restModules, 1)
check("servlet surface", surface.servletModules, 3)

/* ---- 13. blast radius ------------------------------------------------------ */

AppFootprint reach = new AppFootprint()

WorkflowReference wfA = new WorkflowReference(name: "WF A", references: 1, reachState: Fp.MEASURED)
wfA.projectKeys.addAll(["ALPHA", "BETA"])
WorkflowReference wfB = new WorkflowReference(name: "WF B", references: 1, reachState: Fp.MEASURED)
wfB.projectKeys.addAll(["BETA", "GAMMA"])
reach.workflowReferences.addAll([wfA, wfB])

CustomFieldFootprint viaScreen = new CustomFieldFootprint()
viaScreen.name = "Field"
viaScreen.issuesWithValueState = Fp.DISABLED
viaScreen.reachState = Fp.MEASURED
viaScreen.reachProjectKeys.addAll(["ALPHA", "DELTA"])
reach.customFields << viaScreen

Map<String, Long> issuesByProject = [ALPHA: 100L, BETA: 50L, GAMMA: 25L, DELTA: 5L]
reach.finish(issuesByProject)

check("impact union deduplicated", reach.impactedProjectKeys, ["ALPHA", "BETA", "DELTA", "GAMMA"])
check("impact issues counted once per project", reach.impactedIssues, 180L)
check("impact state", reach.impactState, Fp.MEASURED)
ok("impact not partial", !reach.impactPartial)

/* a project without a count makes the total a lower bound, never a silent zero */
Map<String, Long> incomplete = [ALPHA: 100L, BETA: 50L, DELTA: 5L]
reach.finish(incomplete)
check("impact issues lower bound", reach.impactedIssues, 155L)
ok("impact partial when a project is uncounted", reach.impactPartial)

/* a failed path marks the app partial, it does not silently shrink the radius */
WorkflowReference broken = new WorkflowReference(name: "WF C", references: 1, reachState: Fp.ERROR)
reach.workflowReferences << broken
reach.finish(issuesByProject)
ok("impact partial on failed path", reach.impactPartial)
check("impact keeps measured projects", reach.impactedProjectKeys.size(), 4)

/* nothing evaluated at all stays n/e, never zero */
AppFootprint untouched = new AppFootprint()
WorkflowReference unevaluated = new WorkflowReference(name: "WF D", references: 2)
untouched.workflowReferences << unevaluated
untouched.finish(issuesByProject)
check("impact not evaluated", untouched.impactState, Fp.NOT_EVALUATED)
check("impact issues null when not evaluated", untouched.impactedIssues, null)
ok("impact not partial when never evaluated", !untouched.impactPartial)

/* finish() without a count map keeps the project list but no issue number */
reach.finish()
check("impact projects without count map", reach.impactedProjectKeys.size(), 4)
check("impact issues null without count map", reach.impactedIssues, null)

ProjectPartition partition = ProjectPartition.split(
    ["ACTIVE", "ARCHIVED", "UNKNOWN", "ACTIVE"],
    new HashSet<String>(["ACTIVE"]),
    new HashSet<String>(["ARCHIVED"]))
check("project partition keeps active keys", partition.activeKeys, ["ACTIVE"])
check("project partition keeps archived keys", partition.archivedKeys, ["ARCHIVED"])
check("project partition retains unknown keys", partition.unknownKeys, ["UNKNOWN"])
ok("unknown project makes the partition partial", !partition.complete())

check("known active inventory keeps measured detail state when archive is omitted",
    Fp.partitionDisplayState(Fp.MEASURED, true), Fp.MEASURED)
check("incomplete active inventory fails the detail state closed",
    Fp.partitionDisplayState(Fp.MEASURED, false), Fp.ERROR)
check("budgeted reach remains budgeted regardless of inventory",
    Fp.partitionDisplayState(Fp.BUDGET, true), Fp.BUDGET)
check("disabled Issue count stays off",
    Fp.countDisplayState(false, Fp.MEASURED, Long.valueOf(0L)), Fp.DISABLED)
check("measured Issue count needs a value",
    Fp.countDisplayState(true, Fp.MEASURED, null), Fp.ERROR)
check("measured Issue zero remains measured",
    Fp.countDisplayState(true, Fp.MEASURED, Long.valueOf(0L)), Fp.MEASURED)
check("budgeted Issue reach remains not measured",
    Fp.countDisplayState(true, Fp.BUDGET, null), Fp.BUDGET)

ProjectPartition completePartition = ProjectPartition.split(
    ["ACTIVE", "ARCHIVED"],
    new HashSet<String>(["ACTIVE"]),
    new HashSet<String>(["ARCHIVED"]))
ok("known active/archive partition is complete", completePartition.complete())

CustomFieldFootprint splitField = new CustomFieldFootprint(
    name: "Split field",
    issuesWithValue: Long.valueOf(10L),
    issuesWithValueState: Fp.MEASURED,
    activeIssuesWithValue: Long.valueOf(7L),
    archivedIssuesWithValue: Long.valueOf(3L),
    issueSplitState: Fp.MEASURED,
    reachState: Fp.MEASURED,
    reachPartitionState: Fp.MEASURED)
splitField.reachProjectKeys.addAll(["ACTIVE", "ARCHIVED"])
splitField.activeReachProjectKeys.add("ACTIVE")
splitField.archivedReachProjectKeys.add("ARCHIVED")

WorkflowReference splitWorkflow = new WorkflowReference(
    name: "Split workflow", references: 1, reachState: Fp.MEASURED,
    reachPartitionState: Fp.MEASURED)
splitWorkflow.projectKeys.addAll(["SECOND", "ARCHIVED"])
splitWorkflow.activeProjectKeys.add("SECOND")
splitWorkflow.archivedProjectKeys.add("ARCHIVED")

AppFootprint splitApp = new AppFootprint()
splitApp.customFields.add(splitField)
splitApp.workflowReferences.add(splitWorkflow)
splitApp.finish([ACTIVE: 5L, SECOND: 10L], [ARCHIVED: 20L])
check("active field associations aggregate separately", splitApp.activeIssueFieldAssociations, 7L)
check("archived field associations aggregate separately", splitApp.archivedIssueFieldAssociations, 3L)
ok("complete field split stays complete", !splitApp.issueAssociationSplitPartial)
check("active reach union is deduplicated", splitApp.activeImpactedProjectKeys, ["ACTIVE", "SECOND"])
check("archived reach union is deduplicated", splitApp.archivedImpactedProjectKeys, ["ARCHIVED"])
check("active reached issues counted once", splitApp.activeImpactedIssues, 15L)
check("archived reached issues counted once", splitApp.archivedImpactedIssues, 20L)
check("combined reach remains available for compatibility",
    splitApp.impactedProjectKeys, ["ACTIVE", "ARCHIVED", "SECOND"])

Map<String, Object> splitFieldMap = splitField.asMap()
check("field JSON exposes active associations", splitFieldMap.get("activeIssuesWithValue"), 7L)
check("field JSON exposes archived associations", splitFieldMap.get("archivedIssuesWithValue"), 3L)
Map<String, Object> splitWorkflowMap = splitWorkflow.asMap()
check("workflow JSON exposes active reach", splitWorkflowMap.get("activeProjectKeys"), ["SECOND"])

// Aggregator contract only: the live producer marks partitions with unknown keys ERROR.
// Even if a report row is inconsistently labelled MEASURED, keep the unknown bucket
// and do not let a later complete workflow or field erase the partial flags.
WorkflowReference inconsistentWorkflow = new WorkflowReference(reachState: Fp.MEASURED,
    reachPartitionState: Fp.MEASURED, unknownProjectKeys: ["UNKNOWN_WORKFLOW"])
CustomFieldFootprint inconsistentField = new CustomFieldFootprint(reachState: Fp.MEASURED,
    reachPartitionState: Fp.MEASURED, unknownReachProjectKeys: ["UNKNOWN_FIELD"])
AppFootprint guardedWorkflow = new AppFootprint(workflowReferences: [inconsistentWorkflow, splitWorkflow])
guardedWorkflow.finish([SECOND: 10L], [ARCHIVED: 20L])
ok("a later complete workflow does not erase unknown workflow reach",
    guardedWorkflow.workflowReachPartitionPartial)
ok("a later complete workflow does not erase lower-bound impact",
    guardedWorkflow.activeImpactPartial && guardedWorkflow.archivedImpactPartial)
check("unknown workflow keys stay separate from counted projects",
    guardedWorkflow.unknownImpactedProjectKeys, ["UNKNOWN_WORKFLOW"])
AppFootprint guardedField = new AppFootprint(customFields: [inconsistentField, splitField])
guardedField.finish([ACTIVE: 5L], [ARCHIVED: 20L])
ok("a later complete field does not erase unknown field reach",
    guardedField.activeImpactPartial && guardedField.archivedImpactPartial)
check("unknown field keys stay separate from counted projects",
    guardedField.unknownImpactedProjectKeys, ["UNKNOWN_FIELD"])

AppFootprint unclassifiedExtension = new AppFootprint(workflowExtensions: [new WorkflowExtension()])
unclassifiedExtension.finish()
check("unclassified extension is detected without inventing a pre-function", unclassifiedExtension.preFunctionCount, 0)
check("workflow JSON exposes archived reach", splitWorkflowMap.get("archivedProjectKeys"), ["ARCHIVED"])

// A partial partition keeps all known project evidence, but unknown projects
// must not be treated as active or archived work items.
WorkflowReference incompleteWorkflow = new WorkflowReference(name: "Incomplete workflow", references: 1,
    reachState: Fp.MEASURED, reachPartitionState: Fp.ERROR)
incompleteWorkflow.projectKeys.addAll(["ACTIVE", "ARCHIVED", "UNKNOWN"])
incompleteWorkflow.activeProjectKeys.add("ACTIVE")
incompleteWorkflow.archivedProjectKeys.add("ARCHIVED")
incompleteWorkflow.unknownProjectKeys.add("UNKNOWN")
CustomFieldFootprint incompleteField = new CustomFieldFootprint(name: "Incomplete field",
    reachState: Fp.MEASURED, reachPartitionState: Fp.ERROR)
incompleteField.reachProjectKeys.addAll(["FIELD", "ARCHIVED", "FIELD_ARCHIVED", "FIELD_UNKNOWN"])
incompleteField.activeReachProjectKeys.add("FIELD")
incompleteField.archivedReachProjectKeys.addAll(["ARCHIVED", "FIELD_ARCHIVED"])
incompleteField.unknownReachProjectKeys.add("FIELD_UNKNOWN")
AppFootprint incompleteReach = new AppFootprint()
incompleteReach.workflowReferences.add(incompleteWorkflow)
incompleteReach.customFields.add(incompleteField)
incompleteReach.finish([ACTIVE: 5L, FIELD: 7L], [ARCHIVED: 20L, FIELD_ARCHIVED: 3L])
check("incomplete inventories retain the full project union",
    incompleteReach.impactedProjectKeys, ["ACTIVE", "ARCHIVED", "FIELD", "FIELD_ARCHIVED", "FIELD_UNKNOWN", "UNKNOWN"])
check("unclassified projects remain explicit for both sources",
    incompleteReach.unknownImpactedProjectKeys, ["FIELD_UNKNOWN", "UNKNOWN"])
check("known active issues survive a partial partition", incompleteReach.activeImpactedIssues, 12L)
check("field-only archive reach is retained without counting the shared project twice",
    incompleteReach.archivedImpactedIssues, 23L)
check("known split counts form a combined lower bound", incompleteReach.impactedIssues, 35L)
ok("incomplete inventory makes both reach partitions partial",
    incompleteReach.activeImpactPartial && incompleteReach.archivedImpactPartial)
incompleteReach.finish([ACTIVE: 5L, FIELD: 7L], [:])
check("missing archived issue count retains the combined lower bound", incompleteReach.impactedIssues, 12L)
incompleteReach.finish([ACTIVE: 5L, FIELD: 7L], null)
check("no archived count map leaves combined issues unknown", incompleteReach.impactedIssues, null)
check("no archived count map does not erase known active issues", incompleteReach.activeImpactedIssues, 12L)

// With the archive scan off, Jira still has measured active evidence.
WorkflowReference activeWorkflow = new WorkflowReference(name: "Active workflow", references: 1,
    reachState: Fp.MEASURED, reachPartitionState: Fp.DISABLED)
activeWorkflow.projectKeys.add("ACTIVE")
activeWorkflow.activeProjectKeys.add("ACTIVE")
CustomFieldFootprint activeField = new CustomFieldFootprint(name: "Active field",
    reachState: Fp.MEASURED, reachPartitionState: Fp.DISABLED)
activeField.reachProjectKeys.add("FIELD")
activeField.activeReachProjectKeys.add("FIELD")
AppFootprint activeReach = new AppFootprint()
activeReach.workflowReferences.add(activeWorkflow)
activeReach.customFields.add(activeField)
activeReach.finish([ACTIVE: 5L, FIELD: 7L], null)
check("archive off preserves active projects from both sources", activeReach.activeImpactedProjectKeys, ["ACTIVE", "FIELD"])
check("archive off preserves measured active issues", activeReach.activeImpactedIssues, 12L)
check("archive off has no archived issue total", activeReach.archivedImpactedIssues, null)
ok("archive off does not make active reach partial", !activeReach.activeImpactPartial)

// With the archive inventory disabled, reached but unclassified keys can still exist.
activeWorkflow.projectKeys.add("WORKFLOW_UNCLASSIFIED")
activeWorkflow.unknownProjectKeys.add("WORKFLOW_UNCLASSIFIED")
activeField.reachProjectKeys.add("FIELD_UNCLASSIFIED")
activeField.unknownReachProjectKeys.add("FIELD_UNCLASSIFIED")
activeReach.finish([ACTIVE: 5L, FIELD: 7L], null)
check("archive off retains unclassified reach from both sources",
    activeReach.unknownImpactedProjectKeys, ["FIELD_UNCLASSIFIED", "WORKFLOW_UNCLASSIFIED"])
check("unclassified evidence does not become active reach", activeReach.activeImpactedProjectKeys, ["ACTIVE", "FIELD"])
check("unclassified evidence does not become known archive reach", activeReach.archivedImpactedProjectKeys, [])
ok("archive-off reach is incomplete only on the archived side",
    !activeReach.activeImpactPartial && activeReach.archivedImpactPartial && !activeReach.workflowReachPartitionPartial)

AppFootprint failedFieldReach = new AppFootprint()
failedFieldReach.customFields.add(new CustomFieldFootprint(name: "Unreadable field", reachState: Fp.ERROR))
failedFieldReach.finish()
ok("a failed field reach is partial, not unevaluated",
    failedFieldReach.impactState != Fp.NOT_EVALUATED && failedFieldReach.impactPartial)
check("a failed field reach cannot invent an issue count", failedFieldReach.impactedIssues, null)

IssueTotals validTotals = IssueTotals.split(Long.valueOf(100L), Long.valueOf(30L), true)
check("issue total split derives active work items", validTotals.active, 70L)
check("issue total split retains archived work items", validTotals.archived, 30L)
check("valid issue total split is measured", validTotals.state, Fp.MEASURED)

IssueTotals negativeTotals = IssueTotals.split(Long.valueOf(100L), Long.valueOf(110L), true)
check("negative active issue total is rejected", negativeTotals.active, null)
check("negative active issue total is incomplete", negativeTotals.state, Fp.ERROR)

IssueTotals incompleteTotals = IssueTotals.split(Long.valueOf(100L), Long.valueOf(30L), false)
check("incomplete archived count has no active denominator", incompleteTotals.active, null)
check("incomplete archived count is not measured", incompleteTotals.state, Fp.ERROR)

ProjectPartition missingInventories = ProjectPartition.split(["UNKNOWN", null, "UNKNOWN"], null, null)
check("an unavailable inventory does not erase or duplicate a reported key", missingInventories.unknownKeys, ["UNKNOWN"])
ok("an unavailable inventory does not classify an unknown project",
    !missingInventories.complete() && missingInventories.activeKeys.isEmpty() && missingInventories.archivedKeys.isEmpty())
IssueTotals missingInstanceCount = IssueTotals.split(null, 30L, true)
check("an absent instance count cannot supply the active denominator", missingInstanceCount.active, null)
check("a known archive count alone does not make the split measured", missingInstanceCount.state, Fp.ERROR)
IssueTotals missingArchiveCount = IssueTotals.split(100L, null, true)
check("an absent archived count is not treated as zero", missingArchiveCount.state, Fp.ERROR)
check("an absent archived count cannot supply the active denominator", missingArchiveCount.active, null)
IssueTotals negativeArchiveCount = IssueTotals.split(100L, -1L, true)
check("a negative archived count is not measured", negativeArchiveCount.state, Fp.ERROR)
check("a negative archived count cannot inflate the active denominator", negativeArchiveCount.active, null)
IssueTotals allArchived = IssueTotals.split(30L, 30L, true)
check("an instance with only archived issues has a measured zero active count", allArchived.active, 0L)
check("a zero active denominator still comes from measured counts", allArchived.state, Fp.MEASURED)

/* ---- 14. instance-relative impact policy -------------------------------- */

List<List<Object>> impactBoundaryCases = [
    [0L, 10000L, "NO_DETECTABLE_FOOTPRINT", 0],
    [1L, 10000L, "LOW", 4],
    [499L, 10000L, "LOW", 4],
    [500L, 10000L, "MEDIUM", 5],
    [1999L, 10000L, "MEDIUM", 5],
    [2000L, 10000L, "HIGH", 6],
    [4999L, 10000L, "HIGH", 6],
    [5000L, 10000L, "CRITICAL", 7],
    [25000L, 10000L, "CRITICAL", 7]
]
for (List<Object> row : impactBoundaryCases) {
    ImpactDimension dimension = new ImpactDimension(
        "workItems", "Work item reach",
        (Long) row.get(0), (Long) row.get(1), false)
    ImpactAssessment policyResult = ImpactPolicy.assess([dimension], false)
    check("relative impact level " + row.get(0) + "/" + row.get(1),
        policyResult.level, row.get(2))
    check("relative impact rank " + row.get(0) + "/" + row.get(1),
        policyResult.rank, row.get(3))
}

ImpactAssessment cappedImpact = ImpactPolicy.assess([
    new ImpactDimension("associations", "Association density", 250L, 100L, false)
], false)
check("relative impact percentage is capped", cappedImpact.maxPercent.toPlainString(), "100.000000")

ImpactDimension recurringPercent = new ImpactDimension(
    "workItems", "Work item reach", 1L, Long.valueOf(3L), false)
ok("impact reason rounds recurring percentages",
    recurringPercent.reason().contains("33.33%"))

ImpactAssessment maxImpact = ImpactPolicy.assess([
    new ImpactDimension("workItems", "Work item reach", 1L, 100L, false),
    new ImpactDimension("projects", "Project reach", 6L, 10L, false)
], false)
check("highest relative dimension wins", maxImpact.level, "CRITICAL")
check("highest relative dimension is named", maxImpact.reasons.size(), 1)
ok("highest relative reason names projects", maxImpact.reasons.get(0).contains("Project reach"))

ImpactAssessment lowerBoundImpact = ImpactPolicy.assess([
    new ImpactDimension("workItems", "Work item reach", 25L, 100L, true)
], false)
check("partial positive evidence can promote", lowerBoundImpact.level, "HIGH")
ok("partial positive assessment remains partial", lowerBoundImpact.partial)
ok("partial reason is marked lower bound", lowerBoundImpact.reasons.get(0).contains("lower bound"))

ImpactAssessment missingDenominatorImpact = ImpactPolicy.assess([
    new ImpactDimension("workItems", "Work item reach", 5L, null, false)
], false)
check("positive value without denominator requires review",
    missingDenominatorImpact.level, "REVIEW_REQUIRED")

ImpactAssessment incompleteZeroImpact = ImpactPolicy.assess([
    new ImpactDimension("workItems", "Work item reach", 0L, 100L, false)
], true)
check("incomplete zero requires review", incompleteZeroImpact.level, "REVIEW_REQUIRED")

Map<String, Object> relativeImpactMap = maxImpact.asMap()
check("impact map exposes maximum percentage",
    ((BigDecimal) relativeImpactMap.get("maxPercent")).toPlainString(), "60.000000")
check("impact map exposes dimension evidence",
    ((List<Map<String, Object>>) relativeImpactMap.get("dimensions")).size(), 2)

ImpactAssessment candidateZero = new ImpactAssessment(level: "NO_DETECTABLE_FOOTPRINT")
ImpactAssessment candidateLegacy = new ImpactAssessment(level: "LEGACY_ONLY")
ImpactAssessment candidateReview = new ImpactAssessment(level: "REVIEW_REQUIRED")
ImpactAssessment candidateNotScanned = new ImpactAssessment(level: "NOT_SCANNED")
ok("non-system measured zero is a decommission candidate",
    ImpactPolicy.isDecommissionCandidate(false, candidateZero))
ok("system app is never a decommission candidate",
    !ImpactPolicy.isDecommissionCandidate(true, candidateZero))
ok("unknown system status is never a decommission candidate",
    !ImpactPolicy.isDecommissionCandidate(null, candidateZero))
ok("legacy-only app is not a decommission candidate",
    !ImpactPolicy.isDecommissionCandidate(false, candidateLegacy))
ok("review-required app is not a decommission candidate",
    !ImpactPolicy.isDecommissionCandidate(false, candidateReview))
ok("not-scanned app is not a decommission candidate",
    !ImpactPolicy.isDecommissionCandidate(false, candidateNotScanned))

ImpactAssessment assessedApp = ImpactAnalyzer.assessJira(
    app, true, false, true, Long.valueOf(1000L), null,
    Long.valueOf(100L), Long.valueOf(10L), false)
check("Jira highest product dimension wins", assessedApp.level, "MEDIUM")
ok("Jira product reasons expose Issue association density",
    assessedApp.reasons.any { String reason -> reason.contains("Issue-field association density") })
Map<String, Object> assessedAppMap = app.asMap(false, assessedApp)
Map<String, Object> assessedImpactMap = (Map<String, Object>) assessedAppMap.get("impact")
check("Jira JSON app map exposes impact level", assessedImpactMap.get("level"), "MEDIUM")
check("Jira JSON app map preserves raw reach state", assessedImpactMap.get("state"), Fp.NOT_EVALUATED)
check("Jira JSON app map preserves raw reach uncertainty", assessedImpactMap.get("reachPartial"), false)
ok("Jira JSON app map exposes impact dimensions",
    ((List<Map<String, Object>>) assessedImpactMap.get("dimensions")).size() >= 2)

/* ---- incomplete evidence must not turn into a measured zero --------------- */
class JiraSparseImpactCases {
    static void run(Closure check, Closure ok) {
        ProjectPartition absent = ProjectPartition.split(null, ["A"] as Set<String>, ["Z"] as Set<String>)
        ok.call("no reference keys means no active, archived or unknown project membership",
            absent.complete() && absent.activeKeys.isEmpty() && absent.archivedKeys.isEmpty())
        ProjectPartition conflicting = ProjectPartition.split(["A", "B", "C", "C"],
            ["A", "C"] as Set<String>, ["B", "C"] as Set<String>)
        check.call("a project in both inventories stays unknown without affecting exclusive membership",
            [conflicting.activeKeys, conflicting.archivedKeys, conflicting.unknownKeys], [["A"], ["B"], ["C"]])

        ImpactAssessment absentDimensions = ImpactPolicy.assess(null, true)
        check.call("an incomplete collection with no measurements still needs review", absentDimensions.level, "REVIEW_REQUIRED")
        ok.call("an app with no assessment cannot be a decommission candidate",
            !ImpactPolicy.isDecommissionCandidate(false, null))
        ImpactDimension known = new ImpactDimension("known", "Known project reach", 6L, 10L, false)
        ImpactDimension missing = new ImpactDimension("missing", "Unknown issue reach", 6L, 0L, false)
        ImpactAssessment evidence = ImpactPolicy.assess([null, known, missing], false)
        check.call("a missing dimension and a zero denominator do not hide known critical reach", evidence.level, "CRITICAL")
        ok.call("a positive observation without a denominator remains incomplete alongside critical reach", evidence.partial)
        List<Map<String, Object>> published = (List<Map<String, Object>>) evidence.asMap().get("dimensions")
        check.call("only concrete dimensions are published", published.collect { Map<String, Object> row -> row.get("key") },
            ["known", "missing"])
        check.call("a dimension with a zero denominator publishes no percentage", published.get(1).get("percent"), null)

        WorkflowReference ref = new WorkflowReference(name: "Measured project, no issue counts",
            reachState: Fp.MEASURED, reachPartitionState: Fp.MEASURED)
        ref.projectKeys.addAll(["A", "Z"])
        ref.activeProjectKeys.add("A")
        ref.archivedProjectKeys.add("Z")
        AppFootprint appWithArchiveGap = new AppFootprint()
        appWithArchiveGap.workflowReferences.add(ref)
        appWithArchiveGap.finish(null, Collections.<String, Long>emptyMap())
        ImpactAssessment archiveGap = ImpactAnalyzer.assessJira(appWithArchiveGap,
            true, true, true, null, 2L, 100L, 100L, false)
        check.call("known active project reach still sets the level when archived counts are incomplete", archiveGap.level, "CRITICAL")
        ok.call("the missing archive count makes overall impact partial without degrading the project dimension",
            archiveGap.partial && !archiveGap.dimensions.find { ImpactDimension d -> d.key == "impactedProjects" }.partial)
        ImpactDimension issueReach = archiveGap.dimensions.find { ImpactDimension d -> d.key == "impactedIssues" }
        check.call("the missing active issue count is unavailable, not zero percent", issueReach.asMap().get("percent"), null)

        // The project partition can be complete even when the active count
        // lookup omitted one of its projects (e.g. after a count read failed).
        WorkflowReference incompleteCount = new WorkflowReference(name: "Known projects, one missing count",
            reachState: Fp.MEASURED, reachPartitionState: Fp.MEASURED)
        incompleteCount.projectKeys.addAll(["A", "B"])
        incompleteCount.activeProjectKeys.addAll(["A", "B"])
        AppFootprint countGap = new AppFootprint()
        countGap.workflowReferences.add(incompleteCount)
        countGap.finish([A: 3L], Collections.<String, Long>emptyMap())
        ImpactAssessment countedPartially = ImpactAnalyzer.assessJira(countGap,
            true, true, true, 100L, 100L, 100L, 100L, false)
        ImpactDimension activeReach = countedPartially.dimensions.find { ImpactDimension d -> d.key == "impactedIssues" }
        check.call("an omitted project count is kept as a lower bound rather than a complete total",
            [countGap.activeImpactedIssues, activeReach.partial, countedPartially.partial], [3L, true, true])
        ok.call("an omitted count does not undo the complete project partition", !countGap.workflowReachPartitionPartial)

        CustomFieldFootprint historyOnly = new CustomFieldFootprint(name: "Historical field",
            issuesWithValueState: Fp.MEASURED, issuesWithValue: 4L,
            issueSplitState: Fp.MEASURED, activeIssuesWithValue: 0L, archivedIssuesWithValue: 4L)
        AppFootprint archivedUsage = new AppFootprint()
        archivedUsage.customFields.add(historyOnly)
        archivedUsage.finish()
        ok.call("archived field associations are evidence even when no archived project reach was measured",
            archivedUsage.hasArchivedEvidence() && archivedUsage.archivedImpactedProjectKeys.isEmpty())
        check.call("archive-only association evidence contributes no active issues",
            [archivedUsage.activeIssueFieldAssociations, archivedUsage.archivedIssueFieldAssociations], [0L, 4L])
    }
}

JiraSparseImpactCases.run(check, ok)

AppFootprint disabledMachineOutput = new AppFootprint()
disabledMachineOutput.customFields.add(new CustomFieldFootprint(
    issuesWithValueState: Fp.DISABLED, issueSplitState: Fp.DISABLED))
disabledMachineOutput.finish()
Map<String, Object> disabledMachineMap = disabledMachineOutput.asMap(
    false, null, false, false)
Map<String, Object> disabledMachineFootprint =
    (Map<String, Object>) disabledMachineMap.get("footprint")
check("disabled JSON association value is null",
    disabledMachineFootprint.get("issueFieldAssociations"), null)
check("disabled JSON association state is explicit",
    disabledMachineFootprint.get("issueFieldAssociationsState"), Fp.DISABLED)
check("disabled JSON split value is null",
    disabledMachineFootprint.get("activeIssueFieldAssociations"), null)
check("disabled JSON split state is explicit",
    disabledMachineFootprint.get("issueAssociationSplitState"), Fp.DISABLED)

AppFootprint partialMachineOutput = new AppFootprint()
partialMachineOutput.customFields.add(new CustomFieldFootprint(
    issuesWithValue: Long.valueOf(3L), issuesWithValueState: Fp.MEASURED,
    activeIssuesWithValue: Long.valueOf(2L), archivedIssuesWithValue: Long.valueOf(1L),
    issueSplitState: Fp.MEASURED))
partialMachineOutput.customFields.add(new CustomFieldFootprint(
    issuesWithValueState: Fp.BUDGET, issueSplitState: Fp.BUDGET))
partialMachineOutput.finish()
Map<String, Object> partialMachineMap = partialMachineOutput.asMap(
    false, null, true, true)
Map<String, Object> partialMachineFootprint =
    (Map<String, Object>) partialMachineMap.get("footprint")
check("partial JSON association lower bound is null",
    partialMachineFootprint.get("issueFieldAssociations"), null)
check("partial JSON association state is explicit",
    partialMachineFootprint.get("issueFieldAssociationsState"), "partial")
check("partial JSON split lower bound is null",
    partialMachineFootprint.get("activeIssueFieldAssociations"), null)
check("partial JSON split state is explicit",
    partialMachineFootprint.get("issueAssociationSplitState"), "partial")

AppFootprint broadSmallInstance = new AppFootprint()
for (int index = 0; index < 8; index++) {
    CustomFieldFootprint field = new CustomFieldFootprint()
    field.issuesWithValueState = Fp.MEASURED
    field.issuesWithValue = Long.valueOf(0L)
    broadSmallInstance.customFields.add(field)
}
broadSmallInstance.finish()
ImpactAssessment broadSmallImpact = ImpactAnalyzer.assessJira(
    broadSmallInstance, false, false, true, null, null,
    Long.valueOf(10L), Long.valueOf(0L), false)
check("eight of ten Jira custom fields is critical", broadSmallImpact.level, "CRITICAL")

ImpactAssessment broadLargeImpact = ImpactAnalyzer.assessJira(
    broadSmallInstance, false, false, true, null, null,
    Long.valueOf(1000L), Long.valueOf(0L), false)
check("eight of one thousand Jira custom fields is low", broadLargeImpact.level, "LOW")

AppFootprint projectReachApp = new AppFootprint()
projectReachApp.finish()
projectReachApp.impactState = Fp.MEASURED
projectReachApp.impactedProjectKeys.addAll(["A", "B", "C", "D", "E", "F", "G", "H"])
projectReachApp.activeImpactedProjectKeys.addAll(["A", "B", "C", "D", "E", "F", "G", "H"])
ImpactAssessment projectReachImpact = ImpactAnalyzer.assessJira(
    projectReachApp, false, true, true, null, Long.valueOf(10L),
    Long.valueOf(100L), Long.valueOf(10L), false)
check("eight of ten Jira projects is critical", projectReachImpact.level, "CRITICAL")

AppFootprint partialZeroApp = new AppFootprint()
partialZeroApp.workflowReferences.add(new WorkflowReference(name: "Unknown active state", active: null))
partialZeroApp.finish()
ImpactAssessment partialZeroAppImpact = ImpactAnalyzer.assessJira(
    partialZeroApp, false, false, true, null, null,
    Long.valueOf(100L), Long.valueOf(10L), false)
check("partial Jira zero requires review", partialZeroAppImpact.level, "REVIEW_REQUIRED")

ImpactAssessment emptyAppImpact = ImpactAnalyzer.assessJira(
    empty, false, false, true, null, null,
    Long.valueOf(100L), Long.valueOf(10L), false)
check("complete Jira zero is no detectable footprint",
    emptyAppImpact.level, "NO_DETECTABLE_FOOTPRINT")

ImpactAssessment denominatorFailureImpact = ImpactAnalyzer.assessJira(
    app, true, false, true, null, null,
    Long.valueOf(100L), Long.valueOf(5L), true)
check("failed Jira denominator keeps known positive evidence",
    denominatorFailureImpact.level, "LOW")
ok("failed Jira denominator marks result partial", denominatorFailureImpact.partial)

WorkflowReference archivedOnlyReference = new WorkflowReference(
    name: "Archived only", references: 1, reachState: Fp.MEASURED,
    reachPartitionState: Fp.MEASURED)
archivedOnlyReference.projectKeys.add("ARCH")
archivedOnlyReference.archivedProjectKeys.add("ARCH")
AppFootprint archivedOnlyJiraApp = new AppFootprint()
archivedOnlyJiraApp.workflowReferences.add(archivedOnlyReference)
archivedOnlyJiraApp.finish(Collections.<String, Long>emptyMap(), [ARCH: 5L])
ImpactAssessment archivedOnlyJiraImpact = ImpactAnalyzer.assessJira(
    archivedOnlyJiraApp, false, true, true, null, Long.valueOf(10L),
    Long.valueOf(100L), Long.valueOf(10L), false)
check("archive-only Jira dependency is legacy only",
    archivedOnlyJiraImpact.level, "LEGACY_ONLY")
ok("archive-only reason names archived evidence",
    archivedOnlyJiraImpact.reasons.any { String reason -> reason.contains("Archived") })

ImpactAssessment disabledArchiveImpact = ImpactAnalyzer.assessJira(
    empty, false, false, false, null, null,
    Long.valueOf(100L), null, false)
check("disabled Jira archive measurement cannot establish zero",
    disabledArchiveImpact.level, "REVIEW_REQUIRED")

WorkflowReference knownActivePartialReference = new WorkflowReference(
    name: "Known active, archive omitted", references: 1, reachState: Fp.MEASURED,
    reachPartitionState: Fp.DISABLED)
knownActivePartialReference.projectKeys.add("ACTIVE")
knownActivePartialReference.activeProjectKeys.add("ACTIVE")
AppFootprint knownActivePartialApp = new AppFootprint()
knownActivePartialApp.workflowReferences.add(knownActivePartialReference)
knownActivePartialApp.finish([ACTIVE: 9L], null)
check("known active Project survives an incomplete archive partition",
    knownActivePartialApp.activeImpactedProjectKeys, ["ACTIVE"])
check("known active Issues survive an incomplete archive partition",
    knownActivePartialApp.activeImpactedIssues, Long.valueOf(9L))
ok("omitted archive remains explicit without degrading known active reach",
    !knownActivePartialApp.activeImpactPartial && knownActivePartialApp.archivedImpactPartial)

WorkflowReference budgetedArchiveReference = new WorkflowReference(
    name: "Budgeted archive", references: 1, reachState: Fp.MEASURED,
    reachPartitionState: Fp.BUDGET)
AppFootprint budgetedArchiveApp = new AppFootprint()
budgetedArchiveApp.workflowReferences.add(budgetedArchiveReference)
budgetedArchiveApp.finish()
ImpactAssessment budgetedArchiveImpact = ImpactAnalyzer.assessJira(
    budgetedArchiveApp, false, true, true, null, Long.valueOf(10L),
    Long.valueOf(100L), null, false)
check("incomplete Jira archive partition requires review",
    budgetedArchiveImpact.level, "REVIEW_REQUIRED")

// Active issue reach can be the strongest signal without counting archived issues.
WorkflowReference countedReach = new WorkflowReference(name: "Issue reach", references: 1,
    reachState: Fp.MEASURED, reachPartitionState: Fp.MEASURED)
countedReach.projectKeys.addAll(["ACTIVE", "ACTIVE_UNCOUNTED", "ARCHIVED"])
countedReach.activeProjectKeys.addAll(["ACTIVE", "ACTIVE_UNCOUNTED"])
countedReach.archivedProjectKeys.add("ARCHIVED")
AppFootprint countedReachApp = new AppFootprint()
countedReachApp.workflowReferences.add(countedReach)
countedReachApp.finish([ACTIVE: 60L], [ARCHIVED: 700L])
ImpactAssessment countedIssueImpact = ImpactAnalyzer.assessJira(
    countedReachApp, true, true, true, 100L, 1000L, 1000L, 1000L, false)
ImpactDimension countedIssues = countedIssueImpact.dimensions.find { ImpactDimension d -> d.key == "impactedIssues" }
check("impact counts active issues without including archived issues", countedIssues?.numerator, 60L)
check("impact uses the active issue population for its denominator", countedIssues?.denominator, 100L)
check("the known active issue reach can independently drive critical impact", countedIssueImpact.level, "CRITICAL")
ok("missing counts for one active project mark issue reach as a lower bound", countedIssues?.partial == true)
ImpactAssessment withoutIssueCounts = ImpactAnalyzer.assessJira(
    countedReachApp, false, true, true, null, 1000L, 1000L, 1000L, false)
ok("turning off counts omits issue reach rather than publishing a zero",
    !withoutIssueCounts.dimensions.any { ImpactDimension d -> d.key == "impactedIssues" })

File endpointSource = new File(System.getProperty("footprint.source"))
ok("Jira impact contract can read the endpoint source", endpointSource.isFile())
String endpointText = endpointSource.isFile() ? endpointSource.getText("UTF-8") : ""
[
    "Jira reads the instance issue denominator once": "issueManager.getIssueCount()",
    "Jira integrates the instance-aware product analyzer": "ImpactAnalyzer.assessJira(",
    "Jira HTML renders the impact counter legend": '<span class="badge badge-critical">CRITICAL ${criticalApps}</span>',
    "Jira HTML app cards carry a filterable impact level": 'data-impact="${esc(impact.level)}"',
    "Jira HTML app cards render impact reasons": '<ul class="impact-reasons">',
    "Jira CSV exports impact evidence": "impact,impactMaxPercent,impactPartial,impactReasons,impactDimensions",
    "Jira decommission candidates use the shared guarded predicate": "ImpactPolicy.isDecommissionCandidate(app.systemProvided, impact)",
    "Jira system metadata failures remain unknown": "app.systemProvided = null",
    "Jira candidate copy describes the selected report population": "Included in this report, not system-provided",
].each { String name, String fragment -> ok(name, endpointText.contains(fragment)) }
ok("Jira candidate copy no longer claims every candidate is enabled",
    !endpointText.contains("Enabled, not system-provided"))
ok("Jira includeArchived defaults to false",
    endpointText.contains('Fp.booleanParam(queryParams, "includeArchived", false)'))
ok("Jira Archived button loads archive evidence on demand",
    endpointText.contains("[includeArchived: includeArchived ? null : 'true']"))
ok("Jira preserves the archive opt-in across other report links",
    endpointText.contains('includeArchived: includeArchived ? "true" : null'))
ok("Jira inventories archived Projects explicitly",
    endpointText.contains("getArchivedProjects()"))
ok("Jira only inventories archived Projects after archive opt-in",
    (endpointText =~ /if \(includeArchived\) \{\s*try \{\s*for \(Project archivedProject : projectManager\.getArchivedProjects\(\)\)/).find())
ok("Jira counts Issues per archived Project",
    endpointText.contains("issueManager.getIssueCountForProject(archivedProject.getId())"))
ok("Jira streams archived Issue ids",
    endpointText.contains("issueManager.getIssueIdsForProject(archivedProject.getId())"))
ok("Jira loads archived Issues in bounded batches",
    endpointText.contains("issueManager.getIssueObjects(issueIdBatch)"))
ok("Jira rejects an incomplete archived Issue batch",
    endpointText.contains("archivedIssues.size() != issueIdBatch.size()"))
ok("Jira reads app custom-field values from archived Issues",
    endpointText.contains("customField.getValue(issue)"))
ok("Jira does not turn disabled Issue counts into partial Project reach",
    endpointText.contains("app.finish(issueCounts ? activeIssuesByProject : null,"))
ok("Jira partitions reach through the complete Project inventories",
    endpointText.contains("ProjectPartition.split("))
ok("Jira marks an exhausted archived field scan as budgeted",
    endpointText.contains("field.issueSplitState = Fp.BUDGET"))
ok("Jira derives the workflow denominator from active Project reach",
    endpointText.contains("totalActiveProjectWorkflows"))
ok("Jira active workflow completeness does not depend on archive inventory when archive loading is off",
    endpointText.contains("boolean activeProjectWorkflowInventoryComplete = includeReach && workflowInventoryComplete &&\n" +
        "        activeProjectInventoryComplete\n"))
ok("Jira options expose includeArchived",
    endpointText.contains("includeArchived: includeArchived"))
ok("Jira HTML exposes the archived toggle",
    endpointText.contains('>Archived</a>'))
ok("Jira header names the active Project population",
    endpointText.contains('${num(activeProjectIdByKey.size())} active Projects'))
ok("Jira header names the archived Project population",
    endpointText.contains("num(archivedProjectIdByKey.size()) + ' archived Projects'"))
ok("Jira toolbar uses Jira DC Issue terminology",
    endpointText.contains('>Issue counts</a>'))
ok("Jira toolbar uses Jira DC Project terminology",
    endpointText.contains('>Project reach</a>'))
int customFieldSection = endpointText.indexOf('<div class="section-title">Custom Field Footprint</div>')
int workflowSection = endpointText.indexOf('<div class="section-title">Workflow Footprint</div>')
int customFieldTable = endpointText.indexOf('<table class="footprint-table">', customFieldSection)
int workflowTable = endpointText.indexOf('<table class="footprint-table">', workflowSection)
int extensionSection = endpointText.indexOf('<div class="section-title">Workflow Extension Points</div>')
int extensionTable = endpointText.indexOf('<table class="footprint-table">', extensionSection)
ok("Jira Custom Field Footprint uses the shared fixed-layout table",
    customFieldSection >= 0 && workflowSection > customFieldSection &&
    customFieldTable > customFieldSection && customFieldTable < workflowSection)
ok("Jira Workflow Footprint uses the shared fixed-layout table",
    workflowTable > workflowSection && workflowTable < extensionSection &&
    endpointText.contains('.footprint-table { table-layout: fixed; }'))
ok("Jira Workflow Extension Points uses the shared fixed-layout table",
    extensionSection > workflowSection && extensionTable > extensionSection)
/* Every footprint table shares the fixed-layout class - the count is the guard
 * that a new one cannot quietly ship with its own width behaviour. */
ok("no footprint table escapes the shared layout class",
    endpointText.count('<table class="footprint-table">') == 3 &&
    endpointText.count('<table class="') == 3)
ok("Jira wide footprint tables wrap headers and long cell values locally",
    endpointText.contains('.footprint-table th { white-space: normal;') &&
    endpointText.contains('.footprint-table td { overflow-wrap: anywhere; }'))
ok("Jira Custom Field Footprint uses compact measurement headers",
    endpointText.contains('<th class="num" title="${esc(Fp.ISSUES_ACTIVE_TITLE)}">Issues \\u00B7 Active</th>') &&
    endpointText.contains('<th class="num" title="Issues With Value \\u00B7 Archived">Issues \\u00B7 Archived</th>') &&
    endpointText.contains('<th title="Active Projects Reached Via Screens">Screen Reach \\u00B7 Active</th>') &&
    endpointText.contains('<th title="Archived Projects Reached Via Screens">Screen Reach \\u00B7 Archived</th>'))
ok("Jira Workflow Footprint uses compact reach headers",
    endpointText.contains('<th>Active Projects</th>') &&
    endpointText.contains('<th>Archived Projects</th>') &&
    endpointText.contains('<th class="num">Active Issues</th>') &&
    endpointText.contains('<th class="num">Archived Issues</th>'))
ok("Jira Workflow Footprint removes redundant verbose reach headers",
    !endpointText.contains('Active Projects Using This Workflow') &&
    !endpointText.contains('Archived Projects Using This Workflow') &&
    !endpointText.contains('Active Issues In Them') &&
    !endpointText.contains('Archived Issues In Them'))
ok("Jira no longer carries the too-narrow Workflow-only table class",
    !endpointText.contains('workflow-table'))
ok("Jira visible impact reasons use Jira DC Issue terminology",
    endpointText.contains('"Issue-field association density"'))
ok("Jira HTML renders the legacy-only counter",
    endpointText.contains('<span class="badge badge-archived">LEGACY ONLY ${legacyOnlyApps}</span>'))
ok("Jira HTML filters legacy-only assessments",
    endpointText.contains('<option value="LEGACY_ONLY">Legacy only</option>'))
ok("Jira JSON summary exports legacy-only assessments",
    endpointText.contains("legacyOnly: legacyOnlyApps"))
ok("Jira page-export summary exports legacy-only assessments",
    endpointText.contains('exportImpact.put("legacyOnly", Integer.valueOf(legacyOnlyApps))'))
ok("Jira CSV exports active and archived evidence",
    endpointText.contains("activeIssueFieldAssociations,archivedIssueFieldAssociations") &&
    endpointText.contains("activeImpactedProjects,archivedImpactedProjects") &&
    endpointText.contains("activeImpactedIssues,archivedImpactedIssues"))
ok("Jira CSV exports measurement states with nullable evidence",
    endpointText.contains("associationState,issueSplitState") &&
    endpointText.contains("activeReachState,archivedReachState"))
ok("Jira JSON summary masks unavailable association values",
    endpointText.contains("issueFieldAssociations: Fp.measuredValue(") &&
    endpointText.contains("associationSummaryState, Long.valueOf(totalIssueFieldAssociations)"))
ok("Jira JSON masks unavailable reach values",
    endpointText.contains('impactMap.put("projectCount", Fp.measuredValue('))
ok("Jira CSV masks unavailable values",
    endpointText.contains("csv.append(Fp.csvMeasurement("))
ok("Jira Confluence export carries the impact label",
    endpointText.contains('row.put("impactLabel", impact.label)'))
ok("Jira Confluence export renders an Impact column",
    endpointText.contains('out.append(head("Impact"))'))

Map<String, Object> archiveParitySummary = [
    apps: 1, disabledApps: 0, appsWithFootprint: 1, decommissionCandidates: 0,
    impact: [critical: 0, high: 0, medium: 0, low: 1, legacyOnly: 0,
             reviewRequired: 0, noDetectableFootprint: 0],
    customFields: 1,
    activeAssociationState: Fp.MEASURED,
    archivedAssociationState: Fp.MEASURED,
    activeIssueFieldAssociations: 4L,
    archivedIssueFieldAssociations: 3L,
    screenPlacements: 0, workflowReferences: 1, workflowsScanned: 1, workflowsTotal: 1,
    activeReachState: Fp.MEASURED,
    archivedReachState: Fp.MEASURED,
    activeImpactedProjects: 2,
    archivedImpactedProjects: 1,
    activeImpactedIssues: 11L,
    archivedImpactedIssues: 7L,
    customFieldsTotal: 10, customFieldsWithUnresolvedType: 0,
    issueCountsSkippedByBudget: 0, readErrors: 0, observations: 0
] as LinkedHashMap<String, Object>
String archiveParitySummaryHtml = PageExport.renderSummary(archiveParitySummary, Locale.US)
ok("Jira page-export summary labels active Issue associations",
    archiveParitySummaryHtml.contains("Issue-field associations - active"))
ok("Jira page-export summary labels archived Issue associations",
    archiveParitySummaryHtml.contains("Issue-field associations - archived"))
ok("Jira page-export summary labels active Project reach",
    archiveParitySummaryHtml.contains("Projects touched by an app - active"))
ok("Jira page-export summary labels archived Issue reach",
    archiveParitySummaryHtml.contains("Issues in the reach of an app - archived"))

// A reach subtotal is not an independent measurement if its inventory is
// incomplete. Conversely, a disabled partition must not display a stale count.
AppFootprint reachForExport = new AppFootprint()
reachForExport.finish()
check("unmeasured app reach stays unevaluated in the export state",
    PageExport.reachState(reachForExport, true), Fp.NOT_EVALUATED)
WorkflowReference reachForExportWorkflow = new WorkflowReference(name: "Report workflow",
    references: 1, reachState: Fp.MEASURED)
reachForExportWorkflow.projectKeys.add("ALPHA")
reachForExport.workflowReferences.add(reachForExportWorkflow)
reachForExport.finish([ALPHA: 14L])
check("complete app reach is measured in the export state",
    PageExport.reachState(reachForExport, true), Fp.MEASURED)
check("disabled app reach ignores known evidence",
    PageExport.reachState(reachForExport, false), Fp.DISABLED)
reachForExport.finish([:])
check("a missing project issue count makes app reach partial in the export state",
    PageExport.reachState(reachForExport, true), Fp.PARTIAL)

Map<String, Object> reportReachSummary = [
    reachState: PageExport.summaryState(true, true),
    impactedProjects: 1, impactedIssues: 14L,
    activeReachState: PageExport.summaryState(true, false),
    activeImpactedProjects: 1, activeImpactedIssues: 14L,
    archivedReachState: PageExport.summaryState(false, true),
    archivedImpactedProjects: 2, archivedImpactedIssues: 7L
]
String reachSummaryHtml = PageExport.renderSummary(reportReachSummary, Locale.US, false)
ok("export labels the known project count as a lower bound",
    reachSummaryHtml.contains("<td><p>Projects touched by an app - all</p></td><td><p>1 *</p></td>"))
ok("export labels the known issue count as a lower bound",
    reachSummaryHtml.contains("<td><p>Issues in the reach of an app - all</p></td><td><p>14 *</p></td>"))
ok("export retains the measured active issue count",
    reachSummaryHtml.contains("<td><p>Issues in the reach of an app - active</p></td><td><p>14</p></td>"))
ok("export hides a stale archived issue count when archive scanning is off",
    reachSummaryHtml.contains("<td><p>Issues in the reach of an app - archived</p></td><td><p>off</p></td>"))

Map<String, Object> archiveParityAppRow = [
    pluginKey: "example.app", displayName: "Example", vendor: "Vendor", version: "1",
    enabled: true, state: "ENABLED", systemProvided: false, detected: true,
    impactLevel: "LOW", impactLabel: "Low", enabledModules: 1, customFields: 1,
    issueSplitState: Fp.MEASURED,
    activeIssueFieldAssociations: 4L, archivedIssueFieldAssociations: 3L,
    screenPlacements: 0, uniqueScreens: 0, workflows: 1, activeWorkflows: 1,
    workflowReferences: 1,
    activeReachState: Fp.MEASURED, archivedReachState: Fp.MEASURED,
    activeImpactedProjects: 2, archivedImpactedProjects: 1,
    activeImpactedIssues: 11L, archivedImpactedIssues: 7L,
    diagnostics: 0
] as LinkedHashMap<String, Object>
String archiveParityAppsHtml = PageExport.renderApps(
    [archiveParityAppRow], new DecisionRead(), new ExportOutcome(), Locale.US)
ok("Jira page-export app table labels active/archive associations",
    archiveParityAppsHtml.contains("Issue Associations - Active / Archived"))
ok("Jira page-export app table renders active/archive association values",
    archiveParityAppsHtml.contains("4 / 3"))
ok("Jira page-export app table labels active/archive Project reach",
    archiveParityAppsHtml.contains("Projects Touched - Active / Archived"))
ok("Jira page-export app table labels active/archive Issue reach",
    archiveParityAppsHtml.contains("Issues In Reach - Active / Archived"))
ok("Jira app cards expose active Issue associations",
    endpointText.contains('num(app.activeIssueFieldAssociations)') &&
    endpointText.contains('Issue Associations &middot; Active'))
ok("Jira app cards expose archived Issue associations",
    endpointText.contains('num(app.archivedIssueFieldAssociations)') &&
    endpointText.contains('Issue Associations &middot; Archived'))
ok("Jira active summary uses the active reach completeness flag",
    endpointText.contains('Projects Touched \\u00B7 Active${includeReach && (activeReachTotalsPartial || activeReachInventoryIncomplete)'))
ok("Jira archived summary uses the archived reach completeness flag",
    endpointText.contains('Projects Touched \\u00B7 Archived${includeReach && includeArchived && (archivedReachTotalsPartial || archivedReachInventoryIncomplete)'))
ok("Jira association summaries render off when the split is disabled",
    endpointText.contains('${issueCounts && includeArchived ? num(totalActiveIssueFieldAssociations)') &&
    endpointText.contains('${issueCounts && includeArchived ? num(totalArchivedIssueFieldAssociations)'))
ok("Jira aggregate app association renders off when Issue counts are disabled",
    endpointText.contains('${issueCounts ? num(app.issueFieldAssociations)'))
ok("Jira active reach card hides Issue totals when counts are disabled",
    endpointText.contains('${issueCounts && app.activeImpactedIssues != null ?'))
ok("Jira archived reach card hides Issue totals when counts are disabled",
    endpointText.contains('${issueCounts && includeArchived && app.archivedImpactedIssues != null ?'))
ok("Jira interpretation notes define active/archive separation",
    endpointText.contains("Archived Projects and Issues are reported separately"))
ok("Jira uses the shared 50 percent band",
    endpointText.contains('static final BigDecimal CRITICAL_PERCENT = new BigDecimal("50")'))
ok("Jira uses the shared 20 percent band",
    endpointText.contains('static final BigDecimal HIGH_PERCENT = new BigDecimal("20")'))
ok("Jira uses the shared 5 percent band",
    endpointText.contains('static final BigDecimal MEDIUM_PERCENT = new BigDecimal("5")'))
ok("Jira contains no absolute impact count thresholds",
    !(endpointText =~ /(?:CRITICAL|HIGH|MEDIUM)_(?:CONTENT|ASSOCIATIONS|SPACES|ISSUES|PROJECTS|FIELDS|WORKFLOWS)/).find())

/* ---- N. space key validation (OP-950 Q1) --------------------------------- */

/* The defect this replaces: the space key ran through cqlTerm(), which strips
   "~", so the personal space "~cfaysal" became the key "cfaysal". Confluence
   answered zero hits and no error, and the mistake was invisible. The sanitiser
   still behaves that way - it is a search-term cleaner and stays one - but the
   space key no longer goes anywhere near it. */
check("cqlTerm still strips the tilde", PageExport.cqlTerm("~cfaysal"), "cfaysal")
check("personal space key survives validation", PageExport.spaceKeyProblem("~cfaysal"), "")
ok("validated key is not the mangled one", PageExport.cqlTerm("~cfaysal") != "~cfaysal")

check("plain space key accepted", PageExport.spaceKeyProblem("DOCS"), "")
check("lower case space key accepted", PageExport.spaceKeyProblem("docs"), "")
check("digits accepted", PageExport.spaceKeyProblem("DOCS2026"), "")
check("underscore, hyphen and dot accepted", PageExport.spaceKeyProblem("A1_B-C.D"), "")
check("user key style personal space accepted", PageExport.spaceKeyProblem("~a1b2c3d4e5f60718"), "")
check("at sign in a personal key accepted", PageExport.spaceKeyProblem("~n@x"), "")
check("surrounding whitespace is trimmed", PageExport.spaceKeyProblem("  ~cfaysal  "), "")

ok("null key refused", !PageExport.spaceKeyProblem(null).isEmpty())
ok("empty key refused", !PageExport.spaceKeyProblem("").isEmpty())
ok("blank key refused", !PageExport.spaceKeyProblem("   ").isEmpty())
ok("bare tilde refused", !PageExport.spaceKeyProblem("~").isEmpty())
ok("inner tilde refused", !PageExport.spaceKeyProblem("a~b").isEmpty())
ok("inner tilde names the tilde rule", PageExport.spaceKeyProblem("a~b").contains("leading tilde"))
ok("whitespace inside refused", !PageExport.spaceKeyProblem("DO CS").isEmpty())
ok("whitespace refusal says so", PageExport.spaceKeyProblem("DO CS").contains("whitespace"))

/* Every character the CQL sanitiser used to strip is refused outright now:
   silently removing one is exactly what produced a search for a space that does
   not exist. CR and LF are checked embedded, because a trailing one never
   reaches the validator - PageExport.str trims on the way in, so the value that
   is validated is the value that is used. */
["*", "?", "\"", "\\"].each { String bad ->
    ok("space key refuses char " + ((int) bad.charAt(0)), !PageExport.spaceKeyProblem("DOCS" + bad).isEmpty())
}
["\n", "\r", "\t"].each { String bad ->
    ok("space key refuses embedded char " + ((int) bad.charAt(0)),
        !PageExport.spaceKeyProblem("DO" + bad + "CS").isEmpty())
    check("space key trims trailing char " + ((int) bad.charAt(0)),
        PageExport.spaceKeyProblem("DOCS" + bad), "")
}
ok("refusal names the offending character", PageExport.spaceKeyProblem("DOCS*").contains("\"*\""))

/* ---- N+1. parent instruction: id or title, never both (OP-950 Q4) -------- */

check("no parent at all is fine", PageExport.parentProblem("", "", "Report"), "")
check("null parent is fine", PageExport.parentProblem(null, null, "Report"), "")
check("only an id is fine", PageExport.parentProblem("12345", "", "Report"), "")
check("only a title is fine", PageExport.parentProblem("", "Team Reports", "Report"), "")
check("id and title together are refused",
    PageExport.parentProblem("12345", "Team Reports", "Report"), PageExport.PARENT_BOTH)
check("both are refused after trimming",
    PageExport.parentProblem("  12345  ", "  Team Reports  ", "Report"), PageExport.PARENT_BOTH)
check("a whitespace title is no title", PageExport.parentProblem("12345", "   ", "Report"), "")
check("a whitespace id is no id", PageExport.parentProblem("   ", "Team Reports", "Report"), "")
ok("the refusal names both fields", PageExport.PARENT_BOTH.contains("id") && PageExport.PARENT_BOTH.contains("title"))
ok("an over-long parent title is refused",
    !PageExport.parentProblem("", "x" * (PageExport.MAX_TITLE_CHARS + 1), "Report").isEmpty())
check("a parent title at the limit is fine",
    PageExport.parentProblem("", "x" * PageExport.MAX_TITLE_CHARS, "Report"), "")

/* A page cannot be its own parent, and Confluence titles are unique per space.
   Caught before anything is created, not after the container page exists. */
ok("parent title equal to the report title is refused",
    !PageExport.parentProblem("", "Same Title", "Same Title").isEmpty())
ok("the comparison ignores case and padding",
    !PageExport.parentProblem("", "  same title  ", "Same Title").isEmpty())
check("a picked id with an equal report title is untouched",
    PageExport.parentProblem("12345", "", "Same Title"), "")

/* The container page this export creates is not an export page and must never be
   mistaken for one: without the marker a later run refuses to overwrite it. */
ok("parent body carries no export marker", !PageExport.PARENT_BODY.contains(PageExport.MARKER))
ok("parent body names its origin", PageExport.PARENT_BODY.contains("export"))
ok("a parent body page fails the decision read", PageExport.parseDecisions(PageExport.PARENT_BODY).outcome == DecisionRead.FAILED)

/* ---- parent position: the move decision ---------------------------------- */

/* The defect these cover, reproduced on a real instance: an administrator typed a
   parent title that did not exist. The parent page was created correctly and the
   report was not filed underneath it, because the parent was applied on the create
   branch of the report page only. A repeat run takes the update branch.

   The rule now distinguishes intent. A parent named in THIS run - picked from the
   search or created from a typed title - is an instruction and is carried out even
   when the report page already exists. No parent named means the position is not
   touched, which keeps the original protection for a page an administrator moved
   by hand. */

check("nothing named: the position is left alone",
    PageExport.moveDecision(null, "555"), PageExport.MOVE_NOT_REQUESTED)
check("an empty parent id is nothing named",
    PageExport.moveDecision("", "555"), PageExport.MOVE_NOT_REQUESTED)
check("a blank parent id is nothing named",
    PageExport.moveDecision("   ", "555"), PageExport.MOVE_NOT_REQUESTED)
check("nothing named on a top-level page is still nothing named",
    PageExport.moveDecision(null, null), PageExport.MOVE_NOT_REQUESTED)

check("named and the page sits elsewhere: move",
    PageExport.moveDecision("555", "999"), PageExport.MOVE_REQUESTED)
check("named and the page sits at the top level: move",
    PageExport.moveDecision("555", null), PageExport.MOVE_REQUESTED)
check("named and the current parent is an empty string: move",
    PageExport.moveDecision("555", ""), PageExport.MOVE_REQUESTED)

check("named and the page already sits there: skip",
    PageExport.moveDecision("555", "555"), PageExport.MOVE_ALREADY_THERE)
check("the skip tolerates padding on both sides",
    PageExport.moveDecision("  555  ", " 555 "), PageExport.MOVE_ALREADY_THERE)

/* An unreadable current position must not be guessed into a skip. Carrying out the
   instruction is the safe direction: only a positive match skips. */
check("an unknown current position resolves to move, never to skip",
    PageExport.moveDecision("555", null), PageExport.MOVE_REQUESTED)
ok("ids are compared exactly, not by prefix",
    PageExport.moveDecision("55", "555") == PageExport.MOVE_REQUESTED)

/* The three verdicts are distinct strings, so a caller cannot confuse two of
   them by accident. */
ok("the three move decisions are distinct",
    ([PageExport.MOVE_REQUESTED, PageExport.MOVE_NOT_REQUESTED, PageExport.MOVE_ALREADY_THERE] as Set).size() == 3)

/* ---- parent position: the measured verdict ------------------------------- */

/* movePageAsChild returning without throwing, and a PUT that Confluence accepted,
   are reports about themselves. Neither is a measurement of the page tree. What
   goes into the response is what the read-back found. */

Map<String, Object> vNone = PageExport.parentOutcome(null, true, "999", null)
check("no parent named: applied is null, not false", vNone.get("applied"), null)
check("no parent named: no reason either", vNone.get("reason"), null)
Map<String, Object> vBlank = PageExport.parentOutcome("   ", true, null, null)
check("a blank request is the same as no request", vBlank.get("applied"), null)

Map<String, Object> vHit = PageExport.parentOutcome("555", true, "555", null)
check("the read-back named the requested parent: true", vHit.get("applied"), PageExport.PARENT_APPLIED_TRUE)
check("a true verdict carries no reason", vHit.get("reason"), null)
Map<String, Object> vHitPad = PageExport.parentOutcome(" 555 ", true, "555 ", null)
check("the comparison tolerates padding", vHitPad.get("applied"), PageExport.PARENT_APPLIED_TRUE)

/* A read that answered and found the page at the top level is a real measurement
   of a move that did not happen. It is false, not unknown. */
Map<String, Object> vTop = PageExport.parentOutcome("555", true, null, null)
check("read answered, page at the top level: false", vTop.get("applied"), PageExport.PARENT_APPLIED_FALSE)
ok("the false reason says where the page actually sits",
    vTop.get("reason").toString().contains("top level"))

Map<String, Object> vElse = PageExport.parentOutcome("555", true, "999", null)
check("read answered, page under another parent: false", vElse.get("applied"), PageExport.PARENT_APPLIED_FALSE)
ok("the false reason names the page it sits under", vElse.get("reason").toString().contains("999"))
ok("the false reason says the report was written anyway",
    vElse.get("reason").toString().contains("written"))

/* An empty or failed read-back is the case this field exists for. It must never
   be reported as a successful move, and never as a failed one either. */
Map<String, Object> vUnknown = PageExport.parentOutcome("555", false, null, null)
check("the read-back failed: unknown", vUnknown.get("applied"), PageExport.PARENT_APPLIED_UNKNOWN)
ok("unknown is not true", vUnknown.get("applied") != PageExport.PARENT_APPLIED_TRUE)
ok("unknown is not false", vUnknown.get("applied") != PageExport.PARENT_APPLIED_FALSE)
ok("unknown carries a reason", vUnknown.get("reason") != null && !vUnknown.get("reason").toString().isEmpty())
ok("the unknown reason says it was not measured",
    vUnknown.get("reason").toString().contains("not measured"))

/* A failed read-back that also carries an id must still be unknown: the id cannot
   have come from a read that did not answer. */
Map<String, Object> vUnknownId = PageExport.parentOutcome("555", false, "555", null)
check("a failed read-back is unknown even with an id in hand",
    vUnknownId.get("applied"), PageExport.PARENT_APPLIED_UNKNOWN)

/* The move error only sharpens the wording. It never decides the verdict: the
   measurement does. */
Map<String, Object> vErrTrue = PageExport.parentOutcome("555", true, "555", "SomeException: nope")
check("a reported move failure does not beat a read-back that found the parent",
    vErrTrue.get("applied"), PageExport.PARENT_APPLIED_TRUE)
Map<String, Object> vErrFalse = PageExport.parentOutcome("555", true, null, "SomeException: nope")
check("a move failure with a read-back that answered stays false",
    vErrFalse.get("applied"), PageExport.PARENT_APPLIED_FALSE)
ok("the false reason quotes the move failure",
    vErrFalse.get("reason").toString().contains("SomeException: nope"))
Map<String, Object> vErrUnknown = PageExport.parentOutcome("555", false, null, "SomeException: nope")
check("a move failure with no read-back is unknown", vErrUnknown.get("applied"), PageExport.PARENT_APPLIED_UNKNOWN)
ok("the unknown reason quotes the move failure",
    vErrUnknown.get("reason").toString().contains("SomeException: nope"))
ok("a blank move failure adds nothing to the wording",
    PageExport.parentOutcome("555", false, null, "   ").get("reason") == vUnknown.get("reason"))

/* The three states are strings on purpose: a browser that writes
   if (!body.parentApplied) would read a mixed boolean-or-string field as a
   success, which is the silent mismatch this measurement exists to prevent. */
ok("the three applied states are distinct strings",
    ([PageExport.PARENT_APPLIED_TRUE, PageExport.PARENT_APPLIED_FALSE,
      PageExport.PARENT_APPLIED_UNKNOWN] as Set).size() == 3)
ok("no applied state is a boolean",
    !(PageExport.PARENT_APPLIED_TRUE instanceof Boolean) &&
    !(PageExport.PARENT_APPLIED_FALSE instanceof Boolean) &&
    !(PageExport.PARENT_APPLIED_UNKNOWN instanceof Boolean))
ok("every applied state is a non-empty string, so none is falsy in a browser",
    !PageExport.PARENT_APPLIED_TRUE.isEmpty() && !PageExport.PARENT_APPLIED_FALSE.isEmpty() &&
    !PageExport.PARENT_APPLIED_UNKNOWN.isEmpty())

/* ---- parent position: the four decisions end to end ---------------------- */

/* The whole rule in one table: what the run decides to do, and what it then
   reports having measured. The move call itself needs an instance and stays out. */

def scenario = { String wantId, String nowId, boolean readOk, String gotId ->
    String verdictDecision = PageExport.moveDecision(wantId, nowId)
    Map<String, Object> verdict = PageExport.parentOutcome(wantId, readOk, gotId, null)
    return verdictDecision + "/" + String.valueOf(verdict.get("applied"))
}

check("a parent was named and the page moved under it",
    scenario("555", "999", true, "555"), PageExport.MOVE_REQUESTED + "/" + PageExport.PARENT_APPLIED_TRUE)
check("a parent was named and the page did not move",
    scenario("555", "999", true, "999"), PageExport.MOVE_REQUESTED + "/" + PageExport.PARENT_APPLIED_FALSE)
check("no parent was named, so nothing was moved and nothing is claimed",
    scenario(null, "999", true, "999"), PageExport.MOVE_NOT_REQUESTED + "/null")
check("the page already sat under the named parent, so no move and a true verdict",
    scenario("555", "555", true, "555"), PageExport.MOVE_ALREADY_THERE + "/" + PageExport.PARENT_APPLIED_TRUE)
check("a named parent with a read-back that did not answer is unknown",
    scenario("555", "999", false, null), PageExport.MOVE_REQUESTED + "/" + PageExport.PARENT_APPLIED_UNKNOWN)
check("a skipped move with a read-back that did not answer is also unknown",
    scenario("555", "555", false, null), PageExport.MOVE_ALREADY_THERE + "/" + PageExport.PARENT_APPLIED_UNKNOWN)

/* ---- parent position: the ancestor chain of a REST response -------------- */

/* The Jira endpoint reaches Confluence over the application link, so its
   measurement is a parsed JSON response rather than a Page. Ancestors run from the
   root of the space downwards, so the direct parent is the last entry.

   Whether the ancestors array on a PUT actually moves a page in Confluence Data
   Center 10 is NOT VERIFIED - no primary source was readable. That is exactly why
   the read-back below has to be trustworthy: it is the only thing that decides
   what the response claims. */

Map<String, Object> jNull = PageExport.innermostAncestor((Map<String, Object>) null)
check("no response at all is not a measurement", jNull.get("measured"), Boolean.FALSE)
check("no response names no parent", jNull.get("parentId"), null)

Map<String, Object> jAbsent = PageExport.innermostAncestor([id: "1", title: "x"] as Map<String, Object>)
check("a response without an ancestors array is not a measurement",
    jAbsent.get("measured"), Boolean.FALSE)
check("a response without an ancestors array names no parent", jAbsent.get("parentId"), null)

Map<String, Object> jNotList = PageExport.innermostAncestor([ancestors: "nope"] as Map<String, Object>)
check("an ancestors value that is not a list is not a measurement",
    jNotList.get("measured"), Boolean.FALSE)
Map<String, Object> jNullNode = PageExport.innermostAncestor([ancestors: null] as Map<String, Object>)
check("an explicitly null ancestors value is not a measurement",
    jNullNode.get("measured"), Boolean.FALSE)

/* An empty array IS a measurement: Confluence answered and the page sits at the
   top level of the space. */
Map<String, Object> jEmpty = PageExport.innermostAncestor([ancestors: []] as Map<String, Object>)
check("an empty ancestors array is a measurement", jEmpty.get("measured"), Boolean.TRUE)
check("an empty ancestors array means the top level of the space", jEmpty.get("parentId"), null)
ok("an absent array and an empty array are told apart",
    jAbsent.get("measured") != jEmpty.get("measured"))

/* rowsOf answers an absent key and an empty array with the same empty list, which
   is the one distinction that matters here. This is why innermostAncestor does not
   use it, and the contrast is asserted so nobody simplifies it away later. */
ok("rowsOf cannot tell an absent array from an empty one",
    PageExport.rowsOf([id: "1"] as Map<String, Object>, "ancestors").isEmpty() &&
    PageExport.rowsOf([ancestors: []] as Map<String, Object>, "ancestors").isEmpty())

Map<String, Object> jChain = PageExport.innermostAncestor(
    [ancestors: [[id: "100"], [id: "200"], [id: "300"]]] as Map<String, Object>)
check("the direct parent is the last entry", jChain.get("parentId"), "300")
check("a populated ancestors array is a measurement", jChain.get("measured"), Boolean.TRUE)

check("a single ancestor is the direct parent",
    PageExport.innermostAncestor([ancestors: [[id: "100"]]] as Map<String, Object>).get("parentId"), "100")
check("a numeric id survives as a string",
    PageExport.innermostAncestor([ancestors: [[id: 100]]] as Map<String, Object>).get("parentId"), "100")
check("padding is stripped from the id",
    PageExport.innermostAncestor([ancestors: [[id: " 100 "]]] as Map<String, Object>).get("parentId"), "100")
check("an entry without an id falls back to the last usable one",
    PageExport.innermostAncestor(
        [ancestors: [[id: "100"], [title: "no id here"]]] as Map<String, Object>).get("parentId"), "100")
check("an entry that is not a map falls back to the last usable one",
    PageExport.innermostAncestor(
        [ancestors: [[id: "100"], "junk"]] as Map<String, Object>).get("parentId"), "100")
check("a blank ancestor id is not mistaken for the direct parent",
    PageExport.innermostAncestor(
        [ancestors: [[id: "100"], [id: " \t "]]] as Map<String, Object>).get("parentId"), "100")
check("an array of nothing usable names no parent but stays measured",
    PageExport.innermostAncestor([ancestors: [[title: "x"]]] as Map<String, Object>).get("parentId"), null)
check("an array of nothing usable is still a measurement",
    PageExport.innermostAncestor([ancestors: [[title: "x"]]] as Map<String, Object>).get("measured"), Boolean.TRUE)

/* The chain feeds the verdict, so a read-back that did not answer has to arrive as
   unknown and a measured top-level page as false. */
check("a response with no ancestors array becomes unknown, never false",
    PageExport.parentOutcome("555", jAbsent.get("measured") == Boolean.TRUE,
        (String) jAbsent.get("parentId"), null).get("applied"), PageExport.PARENT_APPLIED_UNKNOWN)
check("a measured top-level page becomes false, never unknown",
    PageExport.parentOutcome("555", jEmpty.get("measured") == Boolean.TRUE,
        (String) jEmpty.get("parentId"), null).get("applied"), PageExport.PARENT_APPLIED_FALSE)
check("a measured chain that names the requested parent becomes true",
    PageExport.parentOutcome("300", jChain.get("measured") == Boolean.TRUE,
        (String) jChain.get("parentId"), null).get("applied"), PageExport.PARENT_APPLIED_TRUE)
check("a measured chain that names a grandparent is not a match",
    PageExport.parentOutcome("200", jChain.get("measured") == Boolean.TRUE,
        (String) jChain.get("parentId"), null).get("applied"), PageExport.PARENT_APPLIED_FALSE)

/* The ancestors payload the write sends, mirrored: one entry naming the parent id.
   If that array ever stops matching what the read-back compares against, the two
   halves of the measurement have drifted apart. */
check("the payload shape the write sends is the shape the read-back understands",
    PageExport.innermostAncestor([ancestors: [[id: "555"]]] as Map<String, Object>).get("parentId"), "555")

/* ---- parent position: red before green ----------------------------------- */

/* The same discipline the decision parser gets. The control is the behaviour that
   actually shipped and that the Director reproduced on a real instance: the parent
   was applied on the create branch of the report page only, so a run that took the
   update branch never moved anything, and the response reported the parent from the
   request as though it had been applied.

   Both halves of that are modelled here and measured on every run, so the new rule
   cannot quietly collapse back into it. */

def controlMoveDecision = { String wantId, String nowId ->
    /* The create branch is unreachable for a page that already exists, so the
       shipped code left every existing report page exactly where it was. */
    return PageExport.MOVE_NOT_REQUESTED
}

def controlApplied = { String wantId, boolean readOk, String gotId ->
    /* The shipped response carried the parent from the request and never from a
       read-back, so a named parent read as applied whatever the page tree said. */
    return (wantId == null || wantId.trim().isEmpty()) ? null : PageExport.PARENT_APPLIED_TRUE
}

List<List<Object>> parentCases = [
    /* requested, current parent, read-back answered, actual parent, decision, verdict */
    ["555", "999", Boolean.TRUE,  "555", PageExport.MOVE_REQUESTED,     PageExport.PARENT_APPLIED_TRUE],
    ["555", "999", Boolean.TRUE,  "999", PageExport.MOVE_REQUESTED,     PageExport.PARENT_APPLIED_FALSE],
    ["555", null,  Boolean.TRUE,  null,  PageExport.MOVE_REQUESTED,     PageExport.PARENT_APPLIED_FALSE],
    ["555", "555", Boolean.TRUE,  "555", PageExport.MOVE_ALREADY_THERE, PageExport.PARENT_APPLIED_TRUE],
    ["555", "999", Boolean.FALSE, null,  PageExport.MOVE_REQUESTED,     PageExport.PARENT_APPLIED_UNKNOWN],
    ["555", "555", Boolean.FALSE, null,  PageExport.MOVE_ALREADY_THERE, PageExport.PARENT_APPLIED_UNKNOWN],
    [null,  "999", Boolean.TRUE,  "999", PageExport.MOVE_NOT_REQUESTED, null],
    ["",    null,  Boolean.TRUE,  null,  PageExport.MOVE_NOT_REQUESTED, null],
]

int parentMoveDiffs = 0
int parentControlClaims = 0

parentCases.each { List<Object> row ->
    String requested = (String) row[0]
    String current = (String) row[1]
    boolean readBackOk = Boolean.TRUE.equals(row[2])
    String actual = (String) row[3]
    String label = "[" + String.valueOf(requested) + " under " + String.valueOf(current) +
        ", read " + (readBackOk ? "answered" : "failed") + "]"

    String decision = PageExport.moveDecision(requested, current)
    Object applied = PageExport.parentOutcome(requested, readBackOk, actual, null).get("applied")
    check("decision " + label, decision, row[4])
    check("verdict " + label, applied, row[5])

    if (controlMoveDecision(requested, current) != decision) {
        parentMoveDiffs++
    }
    Object claimed = controlApplied(requested, readBackOk, actual)
    if (claimed == PageExport.PARENT_APPLIED_TRUE && applied != PageExport.PARENT_APPLIED_TRUE) {
        parentControlClaims++
    }
}

ok("the create-only control refuses moves the new rule makes", parentMoveDiffs > 0)
ok("the control claims a parent the measurement does not confirm", parentControlClaims > 0)
ok("every case in the table is distinct", (parentCases.collect { it.toString() } as Set).size() == parentCases.size())

println "red-before-green (parent): " + parentCases.size() + " cases, create-only control refuses " +
    parentMoveDiffs + " moves, claims " + parentControlClaims + " unconfirmed parents"

/* ---- measurement notes: the box colour follows its content --------------- */

/* The defect, reported from a live run: the box was painted yellow while its own
   text read "Nothing failed and nothing was suppressed: these are statements this
   report makes on purpose". The stylesheet coloured .diag as a warning
   unconditionally, so every Measurement notes box was a warning whatever it
   contained.

   The assertions are on the emitted class, not on the text. */

check("observations only: informational", Fp.diagClass(0, 0, false, 0), Fp.DIAG_INFO)

/* The four things that actually degrade this report, each on its own. */
check("an unresolved type field: warning", Fp.diagClass(2, 0, false, 0), Fp.DIAG_WARN)
check("an issue count skipped by the budget: warning", Fp.diagClass(0, 4, false, 0), Fp.DIAG_WARN)
check("a truncated screen reach: warning", Fp.diagClass(0, 0, true, 0), Fp.DIAG_WARN)
check("a suppressed read error: warning", Fp.diagClass(0, 0, false, 7), Fp.DIAG_WARN)
check("a single unresolved type field is enough", Fp.diagClass(1, 0, false, 0), Fp.DIAG_WARN)
check("a single skipped issue count is enough", Fp.diagClass(0, 1, false, 0), Fp.DIAG_WARN)
check("a single read error is enough", Fp.diagClass(0, 0, false, 1), Fp.DIAG_WARN)
check("all four at once: warning", Fp.diagClass(2, 4, true, 7), Fp.DIAG_WARN)

/* Warning wins over an observation standing next to it: a real limitation is not
   made less true by a deliberate statement in the same box. */
ok("a box carrying both kinds is a warning",
    Fp.diagBoxShown(0, 12, 0, false) && Fp.diagClass(0, 0, false, 4) == Fp.DIAG_WARN)

/* The exact case the Director reported: ten observations, nothing failed, nothing
   suppressed. The box appears, and it is informational. */
ok("ten observations and nothing else: the box shows", Fp.diagBoxShown(0, 10, 0, false))
check("ten observations and nothing else: informational", Fp.diagClass(0, 0, false, 0), Fp.DIAG_INFO)

/* No number of observations can colour the box. They are not an input to the
   decision at all, which is what makes that impossible rather than unlikely. */
ok("an observation-only box is never a warning", Fp.diagClass(0, 0, false, 0) != Fp.DIAG_WARN)

/* Visibility is unchanged: the box is not hidden and not split in two. */
ok("a box with nothing at all does not appear", !Fp.diagBoxShown(0, 0, 0, false))
ok("an unresolved type field alone makes the box appear", Fp.diagBoxShown(1, 0, 0, false))
ok("a diagnostic alone makes the box appear", Fp.diagBoxShown(0, 1, 0, false))
ok("a skipped issue count alone makes the box appear", Fp.diagBoxShown(0, 0, 1, false))
ok("a truncated screen reach alone makes the box appear", Fp.diagBoxShown(0, 0, 0, true))

/* Both variants keep the base class, so the box geometry and the list rules in the
   stylesheet apply to either colour. */
ok("the informational variant keeps the base box class", Fp.DIAG_INFO.startsWith("diag "))
ok("the warning variant keeps the base box class", Fp.DIAG_WARN.startsWith("diag "))
ok("the two variants are different classes", Fp.DIAG_INFO != Fp.DIAG_WARN)
ok("the informational variant carries its own modifier", Fp.DIAG_INFO.contains("diag-info"))
ok("the warning variant carries its own modifier", Fp.DIAG_WARN.contains("diag-warn"))
ok("neither variant is the bare base class", Fp.DIAG_INFO != "diag" && Fp.DIAG_WARN != "diag")
ok("the informational variant is not the warning modifier", !Fp.DIAG_INFO.contains("diag-warn"))
ok("the warning variant is not the informational modifier", !Fp.DIAG_WARN.contains("diag-info"))

/* Red before green. The control is the stylesheet that shipped: one class for every
   box, so the colour could not follow the content. */
def controlDiagClass = { int unresolvedCount, int budgetSkipCount, boolean reachTruncated,
                         int readErrorCount -> return "diag" }
List<List<Object>> diagCases = [
    [0, 0, Boolean.FALSE, 0],
    [2, 0, Boolean.FALSE, 0],
    [0, 4, Boolean.FALSE, 0],
    [0, 0, Boolean.TRUE,  0],
    [0, 0, Boolean.FALSE, 7],
]
int diagColourDiffs = 0
diagCases.each { List<Object> row ->
    String mine = Fp.diagClass((int) row[0], (int) row[1], Boolean.TRUE.equals(row[2]), (int) row[3])
    if (controlDiagClass((int) row[0], (int) row[1], Boolean.TRUE.equals(row[2]), (int) row[3]) != mine) {
        diagColourDiffs++
    }
}
ok("the single-class control cannot express either variant", diagColourDiffs == diagCases.size())
ok("the control paints an observation-only box the same as a degraded one",
    controlDiagClass(0, 0, false, 0) == controlDiagClass(2, 4, true, 7) &&
    Fp.diagClass(0, 0, false, 0) != Fp.diagClass(2, 4, true, 7))

/* ---- workflow extension points: fake descriptor graph -------------------- */

/*
 * The walk is duck-typed, so the fakes only need the getters it actually calls.
 * What must NOT be present matters just as much: a plain condition and a result
 * must not answer getConditions(), or isConditionGroup would misread them as
 * nested groups.
 */
class FakeFn {
    String kind = "class"
    Map args = [:]
    String getType() { return kind }
    Map getArgs() { return args }
}

class FakeCond {
    String kind = "class"
    Map args = [:]
    String getType() { return kind }
    Map getArgs() { return args }
}

class FakeCondGroup {
    String kind = "AND"
    List members = []
    String getType() { return kind }
    List getConditions() { return members }
}

class FakeResult {
    List post = []
    List pre = []
    List vals = []
    List getPostFunctions() { return post }
    List getPreFunctions() { return pre }
    List getValidators() { return vals }
}

class FakeCondResult extends FakeResult {
    List conds = []
    List getConditions() { return conds }
}

class FakeRestriction {
    Object group
    Object getConditionsDescriptor() { return group }
}

class FakeAction {
    int identifier = 0
    String label = ""
    List vals = []
    List pre = []
    List post = []
    Object restriction
    Object unconditional
    List conditional = []
    int getId() { return identifier }
    String getName() { return label }
    List getValidators() { return vals }
    List getPreFunctions() { return pre }
    List getPostFunctions() { return post }
    Object getRestriction() { return restriction }
    Object getUnconditionalResult() { return unconditional }
    List getConditionalResults() { return conditional }
}

class FakeStep {
    int identifier = 0
    String label = ""
    List actions = []
    List pre = []
    List post = []
    int getId() { return identifier }
    String getName() { return label }
    List getActions() { return actions }
    List getPreFunctions() { return pre }
    List getPostFunctions() { return post }
}

class FakeWorkflowDescriptor {
    List steps = []
    List initial = []
    List global = []
    Map common = [:]
    Object globalConditions
    List getSteps() { return steps }
    List getInitialActions() { return initial }
    List getGlobalActions() { return global }
    Map getCommonActions() { return common }
    Object getGlobalConditions() { return globalConditions }
}

/* Jira supplies one action inventory across scopes; the descriptor is only a fallback. */
class FakeJiraWorkflowActions {
    List<FakeAction> inventory = []
    boolean inventoryFails
    boolean classificationFails

    Collection<FakeAction> getAllActions() {
        if (inventoryFails) {
            throw new IllegalStateException("inventory unavailable")
        }
        return inventory
    }

    boolean isInitialAction(FakeAction action) { return action.identifier == 1 }

    boolean isGlobalAction(FakeAction action) {
        if (classificationFails) {
            throw new IllegalStateException("scope unavailable")
        }
        return action.identifier == 2
    }

    boolean isCommonAction(FakeAction action) { return action.identifier == 3 }
}

def fn = { String className, String moduleKey ->
    FakeFn f = new FakeFn()
    f.args = moduleKey == null ?
        ["class.name": className] :
        ["class.name": className, "full.module.key": moduleKey]
    return f
}

FakeFn unnamedArgument = new FakeFn(args: [(null): 'com.example.workflow.UnnamedArgument'])
check('a usable descriptor argument does not require an argument name',
    Fp.identityArgs(unnamedArgument), ['com.example.workflow.UnnamedArgument'])

List<FakeAction> scopedActions = (1..5).collect { int id ->
    new FakeAction(identifier: id, label: "Scope ${id}".toString(),
        post: [fn("com.example.workflow.FollowUp", null)])
}
FakeWorkflowDescriptor fallbackDescriptor = new FakeWorkflowDescriptor(
    steps: [new FakeStep(actions: [scopedActions[4], scopedActions[4]])])
FakeJiraWorkflowActions liveWorkflow = new FakeJiraWorkflowActions(inventory: scopedActions.subList(0, 4))
List<String> scopeDiagnostics = new ArrayList<String>()
List<WorkflowExtension> scopedRows = Fp.walkWorkflow(liveWorkflow, fallbackDescriptor, scopeDiagnostics)
check("Jira inventory is authoritative rather than unioned with descriptor actions",
    scopedRows.collect { WorkflowExtension row -> row.transitionId }, [1, 2, 3, 4])
check("native transition scopes stay distinct in report rows",
    scopedRows.collect { WorkflowExtension row -> row.scope }, ["Initial", "Global", "Common", "Transition"])
check("successful Jira inventory emits no diagnostics", scopeDiagnostics, [])

liveWorkflow.classificationFails = true
List<WorkflowExtension> unclassifiedRows = Fp.walkWorkflow(liveWorkflow, fallbackDescriptor, scopeDiagnostics)
check("scope lookup failure keeps the report row as an ordinary transition",
    unclassifiedRows.collect { WorkflowExtension row -> row.scope }, ["Initial", "Transition", "Transition", "Transition"])

liveWorkflow.inventoryFails = true
List<WorkflowExtension> fallbackRows = Fp.walkWorkflow(liveWorkflow, fallbackDescriptor, scopeDiagnostics)
check("failed Jira inventory keeps a once-only descriptor fallback row",
    fallbackRows.collect { WorkflowExtension row -> row.transitionId }, [5])
check("failed Jira inventory is visible in diagnostics",
    scopeDiagnostics, ["transition inventory -> IllegalStateException: inventory unavailable"])

List<WorkflowExtension> noActionRows = new ArrayList<WorkflowExtension>()
Fp.readAction(null, Fp.scopeOf(liveWorkflow, null), noActionRows)
check("an absent action has the ordinary scope and emits no row", Fp.scopeOf(liveWorkflow, null), "Transition")
check("an absent action emits no extension row", noActionRows, [])

class UnreadableWorkflowAction extends FakeAction {
    @Override
    int getId() { throw new IllegalStateException('transition id unreadable') }
}
UnreadableWorkflowAction unknownTransition = new UnreadableWorkflowAction(label: 'First unknown transition',
    post: [fn('com.example.workflow.FollowUp', null)])
UnreadableWorkflowAction secondUnknownTransition = new UnreadableWorkflowAction(label: 'Second unknown transition',
    post: [fn('com.example.workflow.FollowUp', null)])
List<WorkflowExtension> unknownTransitionRows = Fp.walkWorkflow(null,
    new FakeWorkflowDescriptor(initial: [unknownTransition, secondUnknownTransition]), new ArrayList<String>())
check('unreadable IDs keep both workflow rows without inventing an ID or merging the rows',
    unknownTransitionRows.collect { WorkflowExtension row -> [row.transitionName, row.transitionId] },
    [['First unknown transition', null], ['Second unknown transition', null]])

/* ---- attribution: full.module.key carries no separator ------------------- */

/*
 * The value below is verbatim from the workflow Jira ships in
 * WEB-INF/classes/jira-workflow.xml. Plugin key and module key sit flush
 * against each other, which is why the split-on-colon reflex is wrong.
 */
String shippedValue = "com.atlassian.jira.plugin.system.workflowassigntocurrentuser-function"
String systemWorkflowPlugin = "com.atlassian.jira.plugin.system.workflow"

check("owner of the shipped Jira value",
    Fp.fullModuleOwner(shippedValue, [systemWorkflowPlugin, "com.example.other"]),
    systemWorkflowPlugin)
check("module key of the shipped Jira value",
    Fp.moduleKeyOf(shippedValue, systemWorkflowPlugin),
    "assigntocurrentuser-function")

ok("the shipped value carries no colon at all", !shippedValue.contains(":"))

/* red before green: the reflex implementation, and what it would have done */
def splitOnColon = { String value ->
    int at = value == null ? -1 : value.indexOf(":")
    return at < 0 ? null : value.substring(0, at)
}
ok("split-on-colon finds no owner where the prefix match finds one",
    splitOnColon(shippedValue) == null &&
    Fp.fullModuleOwner(shippedValue, [systemWorkflowPlugin]) == systemWorkflowPlugin)

check("longest plugin key wins over a shorter one that prefixes it",
    Fp.fullModuleOwner("com.acme.app.propost-fn", ["com.acme.app", "com.acme.app.pro"]),
    "com.acme.app.pro")
check("remainder after the longest key",
    Fp.moduleKeyOf("com.acme.app.propost-fn", "com.acme.app.pro"), "post-fn")
check("no owner when nothing matches",
    Fp.fullModuleOwner("com.other.thing-fn", ["com.acme.app"]), null)
check("no owner for a null value", Fp.fullModuleOwner(null, ["com.acme.app"]), null)
check("no owner without candidates", Fp.fullModuleOwner("com.acme.appx", null), null)
check("empty candidate keys are ignored",
    Fp.fullModuleOwner("com.acme.appx", ["", null, "com.acme.app"]), "com.acme.app")
check("module key is null when the key is the whole value",
    Fp.moduleKeyOf("com.acme.app", "com.acme.app"), null)

/* ---- one chain, positions and length ------------------------------------- */

FakeAction transition = new FakeAction()
transition.identifier = 11
transition.label = "Start Progress"
FakeResult unconditional = new FakeResult()
unconditional.post = [
    fn("com.atlassian.jira.workflow.function.issue.UpdateIssueStatusFunction", null),
    fn("com.acme.app.AcmePostFunction", "com.acme.appacme-post-fn"),
    fn("com.atlassian.jira.workflow.function.issue.GenerateChangeHistoryFunction", null),
]
transition.unconditional = unconditional

List<WorkflowExtension> walked = Fp.walkWorkflow(null,
    new FakeWorkflowDescriptor(steps: [new FakeStep(identifier: 1, label: "Open", actions: [transition])]),
    [])

check("three post functions found", walked.size(), 3)
check("the app function sits second", walked[1].position, 2)
check("chain length is carried on every entry", walked[1].chainLength, 3)
check("transition name is carried", walked[1].transitionName, "Start Progress")
check("transition id is carried", walked[1].transitionId, Integer.valueOf(11))
check("kind is the post function kind", walked[1].kind, Fp.KIND_POST_FUNCTION)
check("the module key arg is read", walked[1].fullModuleKey, "com.acme.appacme-post-fn")
check("a native function has no module key arg", walked[0].fullModuleKey, null)

/* ---- ordering: what runs behind the app function ------------------------- */

walked.each { WorkflowExtension e ->
    e.workflowName = "Acme Workflow"
    String owner = Fp.fullModuleOwner(e.fullModuleKey, ["com.acme.app"])
    /* the class index covers every plugin, so a native function's owner is read like any other */
    e.ownerPluginKey = owner ?: "com.atlassian.jira.plugin.system.workflow"
    e.attribution = owner == null ? Fp.BY_MODULE_CLASS : Fp.BY_MODULE_KEY
}
Fp.markOrdering(walked)

check("one native function runs behind the app function", walked[1].followedBy, 1)
check("and it belongs to another provider", walked[1].followedByOther, 1)
ok("so the app function is flagged as an ordering dependency", walked[1].orderingRisk)
ok("the last entry in the chain is never flagged", !walked[2].orderingRisk)
check("the last entry has nothing behind it", walked[2].followedBy, 0)

/* an app function at the end of the chain carries no ordering dependency */
FakeAction tail = new FakeAction(identifier: 21, label: "Resolve")
tail.unconditional = new FakeResult(post: [
    fn("com.atlassian.jira.workflow.function.issue.UpdateIssueStatusFunction", null),
    fn("com.acme.app.AcmePostFunction", "com.acme.appacme-post-fn"),
])
List<WorkflowExtension> tailWalk = Fp.walkWorkflow(null,
    new FakeWorkflowDescriptor(steps: [new FakeStep(identifier: 1, label: "Open", actions: [tail])]), [])
tailWalk.each { WorkflowExtension e ->
    e.workflowName = "Acme Workflow"
    e.ownerPluginKey = Fp.fullModuleOwner(e.fullModuleKey, ["com.acme.app"])
}
Fp.markOrdering(tailWalk)
ok("an app post function that runs last is not an ordering dependency",
    !tailWalk[1].orderingRisk && tailWalk[1].followedBy == 0)

/* ---- conditional branches are separate chains ---------------------------- */

FakeAction branched = new FakeAction(identifier: 31, label: "Branch")
branched.unconditional = new FakeResult(post: [fn("com.acme.app.One", "com.acme.appone")])
FakeCondResult branchOne = new FakeCondResult()
branchOne.post = [fn("com.acme.app.Two", "com.acme.apptwo")]
branched.conditional = [branchOne]

List<WorkflowExtension> branchWalk = Fp.walkWorkflow(null,
    new FakeWorkflowDescriptor(steps: [new FakeStep(identifier: 1, label: "Open", actions: [branched])]), [])
branchWalk.each { WorkflowExtension e ->
    e.workflowName = "Branchy"
    e.ownerPluginKey = Fp.fullModuleOwner(e.fullModuleKey, ["com.acme.app"])
}
Fp.markOrdering(branchWalk)

check("both branches are walked", branchWalk.size(), 2)
ok("the two branches are not the same chain", branchWalk[0].chain != branchWalk[1].chain)
ok("nothing is reported as running behind across a branch boundary",
    branchWalk[0].followedBy == 0 && branchWalk[1].followedBy == 0)

/* ---- nested condition groups --------------------------------------------- */

FakeCondGroup inner = new FakeCondGroup(kind: "OR", members: [
    new FakeCond(args: ["class.name": "com.acme.app.CondA", "full.module.key": "com.acme.appcond-a"]),
    new FakeCond(args: ["class.name": "com.acme.app.CondB", "full.module.key": "com.acme.appcond-b"]),
])
FakeCondGroup outer = new FakeCondGroup(kind: "AND", members: [
    new FakeCond(args: ["class.name": "com.acme.app.CondTop", "full.module.key": "com.acme.appcond-top"]),
    inner,
])
FakeAction gated = new FakeAction(identifier: 41, label: "Gated")
gated.restriction = new FakeRestriction(group: outer)

List<WorkflowExtension> condWalk = Fp.walkWorkflow(null,
    new FakeWorkflowDescriptor(steps: [new FakeStep(identifier: 1, label: "Open", actions: [gated])]), [])

check("every condition is found once, nesting included", condWalk.size(), 3)
check("all three are conditions",
    condWalk.count { WorkflowExtension e -> e.kind == Fp.KIND_CONDITION }, 3)
ok("the nested group is reported under its own chain path",
    condWalk.any { WorkflowExtension e -> e.chain.contains("group 1") })
ok("the top level condition is not inside the nested path",
    condWalk.find { WorkflowExtension e -> e.className == "com.acme.app.CondTop" }
        .chain.contains("group 1") == false)
check("the top level condition is alone in its own chain",
    condWalk.find { WorkflowExtension e -> e.className == "com.acme.app.CondTop" }.chainLength, 1)

/* ---- a common action is counted once, not once per step ------------------ */

FakeAction common = new FakeAction(identifier: 51, label: "Common Transition")
common.unconditional = new FakeResult(post: [fn("com.acme.app.Shared", "com.acme.appshared")])
FakeWorkflowDescriptor shared = new FakeWorkflowDescriptor(
    common: [51: common],
    steps: [
        new FakeStep(identifier: 1, label: "Open", actions: [common]),
        new FakeStep(identifier: 2, label: "In Progress", actions: [common]),
        new FakeStep(identifier: 3, label: "Done", actions: [common]),
    ])
List<WorkflowExtension> sharedWalk = Fp.walkWorkflow(null, shared, [])
check("a common action referenced by three steps is reported once", sharedWalk.size(), 1)

/* ---- step level and global conditions are not silently dropped ----------- */

FakeWorkflowDescriptor withStepFns = new FakeWorkflowDescriptor(
    steps: [new FakeStep(identifier: 1, label: "Open",
        post: [fn("com.acme.app.StepFn", "com.acme.appstep-fn")])],
    globalConditions: new FakeCondGroup(kind: "AND",
        members: [new FakeCond(args: ["class.name": "com.acme.app.GlobalCond",
                                      "full.module.key": "com.acme.appglobal-cond"])]))
List<WorkflowExtension> edgeWalk = Fp.walkWorkflow(null, withStepFns, [])
check("step post function and global condition are both found", edgeWalk.size(), 2)
ok("the step function keeps the step scope",
    edgeWalk.any { WorkflowExtension e -> e.scope == "Step" && e.kind == Fp.KIND_POST_FUNCTION })
ok("the global condition keeps the workflow scope",
    edgeWalk.any { WorkflowExtension e -> e.scope == "Workflow" && e.kind == Fp.KIND_CONDITION })

/* ---- the walk never throws on a broken graph ----------------------------- */

check("a null descriptor yields nothing", Fp.walkWorkflow(null, null, []).size(), 0)
check("an empty descriptor yields nothing",
    Fp.walkWorkflow(null, new FakeWorkflowDescriptor(), []).size(), 0)
check("an entry without args is still counted",
    Fp.walkWorkflow(null, new FakeWorkflowDescriptor(
        steps: [new FakeStep(identifier: 1, label: "Open",
            actions: [new FakeAction(identifier: 1, label: "Go",
                unconditional: new FakeResult(post: [new Object()]))])]), []).size(), 1)

/* ---- sparse and recursive workflow descriptors -------------------------- */

({ ->
    FakeAction sparse = new FakeAction(identifier: 71, label: "Sparse transition",
        pre: null, vals: [null, fn("com.acme.Validator", null)], conditional: null)
    FakeWorkflowDescriptor partial = new FakeWorkflowDescriptor(initial: [null, sparse],
        global: null, common: null, steps: null)
    List<WorkflowExtension> sparseRows = Fp.walkWorkflow(null, partial, [])
    check("missing descriptor collections and null entries do not hide the remaining validator",
        sparseRows.collect { WorkflowExtension row -> row.className }, ["com.acme.Validator"])
    WorkflowExtension validator = sparseRows.find { WorkflowExtension row -> row.className == "com.acme.Validator" }
    check("the remaining validator keeps its original slot and chain length",
        [validator?.position, validator?.chainLength], [2, 2])

    FakeCondGroup cycle = new FakeCondGroup(kind: "OR")
    cycle.members.add(new FakeCond(args: ["class.name": "com.acme.RepeatedCondition"]))
    cycle.members.add(cycle)
    FakeCondGroup missingType = new FakeCondGroup(kind: null, members: [
        null, new FakeCondGroup(kind: "AND"),
        new FakeCondGroup(kind: "", members: [new FakeCond(args: ["class.name": "com.acme.UntypedCondition"])]),
        cycle
    ])
    FakeAction cyclic = new FakeAction(identifier: 72, label: "Cyclic restriction",
        restriction: new FakeRestriction(group: missingType))
    FakeAction later = new FakeAction(identifier: 73, label: "Later transition",
        post: [fn("com.acme.LaterFunction", null)])
    List<WorkflowExtension> recursive = Fp.walkWorkflow(null,
        new FakeWorkflowDescriptor(initial: [cyclic, later]), [])
    List<WorkflowExtension> repeated = recursive.findAll { WorkflowExtension row -> row.className == "com.acme.RepeatedCondition" }
    check("recursion stops at the depth limit without discarding the allowed condition paths", repeated.size(), 12)
    check("a cyclic group does not prevent reading the next transition",
        recursive.find { WorkflowExtension row -> row.className == "com.acme.LaterFunction" }?.transitionId, 73)
    check("untyped parent and child groups keep the path without empty type labels",
        recursive.find { WorkflowExtension row -> row.className == "com.acme.UntypedCondition" }?.chain,
        "transition conditions / group 2")

    FakeAction conditionalGaps = new FakeAction(identifier: 74, label: "Conditional gaps", conditional: [
        null, new FakeCondResult(conds: null, pre: [fn("com.acme.Prepare", null)], vals: [fn("com.acme.Validate", null)],
            post: [fn("com.acme.Complete", null)])
    ])
    List<WorkflowExtension> resultRows = Fp.walkWorkflow(null,
        new FakeWorkflowDescriptor(initial: [conditionalGaps]), [])
    check("the remaining result keeps its branch number and all three extension chains",
        resultRows.collect { WorkflowExtension row -> row.chain },
        ["conditional result 2 pre-functions", "conditional result 2 validators", "conditional result 2 post-functions"])

    FakeAction earlier = new FakeAction(identifier: 75, label: "Earlier",
        post: [fn("com.acme.First", null), fn("com.acme.Second", null)])
    FakeAction independent = new FakeAction(identifier: 76, label: "Independent",
        post: [fn("com.acme.Independent", null)])
    List<WorkflowExtension> ordering = Fp.walkWorkflow(null,
        new FakeWorkflowDescriptor(initial: [earlier, independent]), [])
    ordering.each { WorkflowExtension row ->
        row.workflowName = "Ordering fixture"
        row.ownerPluginKey = row.className == "com.acme.First" ? "com.acme" : "com.other"
    }
    Collections.reverse(ordering)
    Fp.markOrdering(ordering)
    WorkflowExtension first = ordering.find { WorkflowExtension row -> row.className == "com.acme.First" }
    check("ordering uses descriptor slots rather than input order",
        [first?.followedBy, first?.followedByOther, first?.orderingStatus], [1, 1, Fp.ORDERING_YES])
    WorkflowExtension isolated = ordering.find { WorkflowExtension row -> row.className == "com.acme.Independent" }
    check("a same-named chain on a different transition has no followers",
        [isolated?.followedBy, isolated?.followedByOther, isolated?.orderingStatus], [0, 0, Fp.ORDERING_NO])
}).call()

/* ---- attribution: the two-tier fallback --------------------------------- */

/*
 * Measured on Jira 11.3.8: only post functions carry full.module.key.
 * AddWorkflowTransitionConditionParams and AddWorkflowTransitionValidatorParams
 * write class.name and nothing else, both taking it from
 * AbstractWorkflowModuleDescriptor.getImplementationClass(). A ScriptRunner
 * condition therefore reaches the descriptor looking exactly like this.
 */
Map<String, String> implOwners = [
    "com.onresolve.jira.groovy.GroovyCondition": "com.onresolve.jira.groovy.groovyrunner",
    "com.onresolve.jira.groovy.GroovyValidator": "com.onresolve.jira.groovy.groovyrunner",
]
/*
 * getModuleClass() on the same modules reports a JIRA factory, not an app class.
 * Measured on the live instance: ScriptRunner's script-condition module reports
 * com.atlassian.jira.plugin.workflow.WorkflowPluginConditionFactory.
 */
Map<String, String> factoryOwners = [
    "com.atlassian.jira.plugin.workflow.WorkflowPluginConditionFactory": "com.onresolve.jira.groovy.groovyrunner",
    "com.acme.app.LegacyThing": "com.acme.app",
]
List<String> installedKeys = ["com.onresolve.jira.groovy.groovyrunner", "com.acme.app"]

WorkflowExtension srCondition = new WorkflowExtension(
    kind: Fp.KIND_CONDITION,
    className: "com.onresolve.jira.groovy.GroovyCondition")
Fp.resolveOwner(srCondition, installedKeys, implOwners, factoryOwners)
check("an app condition without full.module.key is still attributed",
    srCondition.ownerPluginKey, "com.onresolve.jira.groovy.groovyrunner")
check("and it is reported as a class match, not a module key match",
    srCondition.attribution, Fp.BY_MODULE_CLASS)
check("with no module key to show, because the class serves many modules",
    srCondition.moduleKey, null)

WorkflowExtension srValidator = new WorkflowExtension(
    kind: Fp.KIND_VALIDATOR,
    className: "com.onresolve.jira.groovy.GroovyValidator")
Fp.resolveOwner(srValidator, installedKeys, implOwners, factoryOwners)
check("an app validator is attributed the same way",
    srValidator.ownerPluginKey, "com.onresolve.jira.groovy.groovyrunner")

/* red before green: without the implementation index the class path finds nothing */
WorkflowExtension withoutImplIndex = new WorkflowExtension(
    kind: Fp.KIND_CONDITION,
    className: "com.onresolve.jira.groovy.GroovyCondition")
Fp.resolveOwner(withoutImplIndex, installedKeys, [:], factoryOwners)
ok("the factory index alone cannot attribute a condition",
    withoutImplIndex.ownerPluginKey == null)

/* the module key path still wins where the arg exists */
WorkflowExtension srPostFunction = new WorkflowExtension(
    kind: Fp.KIND_POST_FUNCTION,
    className: "com.onresolve.jira.groovy.GroovyFunctionPlugin",
    fullModuleKey: "com.onresolve.jira.groovy.groovyrunnerscriptrunner-workflow-function-com.onresolve.scriptrunner.canned.jira.workflow.postfunctions.AddWatcher")
Fp.resolveOwner(srPostFunction, installedKeys, implOwners, factoryOwners)
check("a post function is attributed by its module key",
    srPostFunction.attribution, Fp.BY_MODULE_KEY)
check("and the module key survives the separatorless split",
    srPostFunction.moduleKey,
    "scriptrunner-workflow-function-com.onresolve.scriptrunner.canned.jira.workflow.postfunctions.AddWatcher")

/* a native entry whose owner is in no index stays unattributed */
WorkflowExtension nativeFunction = new WorkflowExtension(
    kind: Fp.KIND_POST_FUNCTION,
    className: "com.atlassian.jira.workflow.function.issue.UpdateIssueStatusFunction")
Fp.resolveOwner(nativeFunction, installedKeys, implOwners, factoryOwners)
ok("a native function belongs to no app", nativeFunction.ownerPluginKey == null)

/* an entry with neither handle is left alone rather than guessed at */
WorkflowExtension blank = new WorkflowExtension(kind: Fp.KIND_POST_FUNCTION)
Fp.resolveOwner(blank, installedKeys, implOwners, factoryOwners)
Fp.resolveOwner(null, installedKeys, implOwners, factoryOwners)
Fp.identifyModule(null, Collections.<String>emptyList())
ok("an entry with no class and no module key is not attributed",
    blank.ownerPluginKey == null && blank.attribution == null)

WorkflowExtension ownerWithoutModule = new WorkflowExtension(kind: Fp.KIND_POST_FUNCTION,
    fullModuleKey: "com.example.app", className: "com.example.factory.Other")
Fp.resolveOwner(ownerWithoutModule, ["com.example.app"], null, ["com.example.factory.Other": "com.example.other"])
check("a key containing only the installed app name still identifies its owner",
    ownerWithoutModule.ownerPluginKey, "com.example.app")
ok("owner evidence alone does not invent a module or its provenance",
    ownerWithoutModule.moduleKey == null && ownerWithoutModule.moduleKeySource == null)
WorkflowExtension factoryFallback = new WorkflowExtension(kind: Fp.KIND_POST_FUNCTION,
    fullModuleKey: "", className: "com.example.factory.Other")
Fp.resolveOwner(factoryFallback, ["com.example.app"], null, ["com.example.factory.Other": "com.example.other"])
check("an absent implementation index can still leave factory-class ownership evidence",
    factoryFallback.ownerPluginKey, "com.example.other")
check("a stale owner prefix cannot be stripped from an unrelated module key",
    Fp.moduleKeyOf("com.example.otherpost-function", "com.example.app"), null)
check("an installed parent key cannot steal a module from a longer match seen first",
    Fp.fullModuleOwner("com.example.app.procondition", ["com.example.app.pro", "com.example.app"]),
    "com.example.app.pro")

/* ---- naming the module behind an entry ----------------------------------- */

/*
 * Measured on the live instance: an implementation class does NOT identify a
 * module. 72 modules carry one, across 34 app+class pairs, and 4 of those pairs
 * cover several modules. ScriptRunner's GroovyCondition alone covers
 * script-condition plus every canned condition module. So the class cannot name
 * the module, and the entry's own arguments are the only remaining handle.
 */
List<String> scriptRunnerModules = [
    "script-condition",
    "script-validator",
    "rungroovy-function",
    "scriptrunner-workflow-function-com.onresolve.scriptrunner.canned.jira.workflow.conditions.AllSubtasksResolvedCondition",
    "scriptrunner-workflow-function-com.onresolve.scriptrunner.canned.jira.workflow.validators.CommentRequiredValidator",
    "scriptrunner-workflow-function-com.onresolve.scriptrunner.canned.jira.workflow.postfunctions.AddWatcher",
]

class FakeArgs {
    Map args = [:]
    Map getArgs() { return args }
}

/* the canned-script argument is verbatim from the jira-test descriptor */
WorkflowExtension canned = new WorkflowExtension(kind: Fp.KIND_CONDITION,
    className: "com.onresolve.jira.groovy.GroovyCondition")
canned.identity.addAll(Fp.identityArgs(new FakeArgs(args: [
    "class.name": "com.onresolve.jira.groovy.GroovyCondition",
    "canned-script": "com.onresolve.scriptrunner.canned.jira.workflow.conditions.AllSubtasksResolvedCondition",
    "FIELD_FUNCTION_ID": "52102ccb-3d58-4b9f-add0-ae54c1eece56",
    "RESOLUTION_FIELD_NAME": "",
])))
Fp.identifyModule(canned, scriptRunnerModules)
check("the canned condition module is named from the descriptor argument",
    canned.moduleKey,
    "scriptrunner-workflow-function-com.onresolve.scriptrunner.canned.jira.workflow.conditions.AllSubtasksResolvedCondition")
check("and the report says where that name came from",
    canned.moduleKeySource, Fp.BY_DESCRIPTOR_ARGUMENT)

check("class.name and full.module.key are never identity material",
    Fp.identityArgs(new FakeArgs(args: [
        "class.name": "com.onresolve.jira.groovy.GroovyCondition",
        "full.module.key": "com.acme.appthing"])),
    [])
check("a flat token identifies nothing and is dropped, whatever its length",
    Fp.identityArgs(new FakeArgs(args: ["a": "short", "b": "TESTPROJ", "c": "",
                                        "d": "jira-administrators"])),
    [])
check("repeated descriptor metadata is one candidate and an omitted value contributes no evidence",
    Fp.identityArgs(new FakeArgs(args: [primary: " com.acme.workflow.Handler ",
        duplicate: "com.acme.workflow.Handler", omitted: null, alternative: "com.acme.workflow.Backup"])),
    ["com.acme.workflow.Backup", "com.acme.workflow.Handler"])

/* ambiguity must produce silence, not a guess */
WorkflowExtension ambiguous = new WorkflowExtension(kind: Fp.KIND_CONDITION)
ambiguous.identity.addAll(["com.onresolve.scriptrunner.canned.jira.workflow"])
Fp.identifyModule(ambiguous, scriptRunnerModules)
ok("an argument matching several modules names none of them",
    ambiguous.moduleKey == null && ambiguous.moduleKeySource == null)

/* an entry that already knows its module is never second-guessed */
WorkflowExtension alreadyNamed = new WorkflowExtension(kind: Fp.KIND_POST_FUNCTION,
    moduleKey: "rungroovy-function", moduleKeySource: Fp.BY_MODULE_KEY_ARG)
alreadyNamed.identity.addAll(["com.onresolve.scriptrunner.canned.jira.workflow.postfunctions.AddWatcher"])
Fp.identifyModule(alreadyNamed, scriptRunnerModules)
check("a module named by full.module.key is left alone",
    alreadyNamed.moduleKey, "rungroovy-function")
check("and keeps its provenance", alreadyNamed.moduleKeySource, Fp.BY_MODULE_KEY_ARG)

/* nothing to go on stays nothing */
WorkflowExtension bare = new WorkflowExtension(kind: Fp.KIND_VALIDATOR)
Fp.identifyModule(bare, scriptRunnerModules)
ok("an entry without arguments names no module", bare.moduleKey == null)
WorkflowExtension noModules = new WorkflowExtension(kind: Fp.KIND_VALIDATOR)
noModules.identity.addAll(["com.onresolve.scriptrunner.canned.jira.workflow.validators.CommentRequiredValidator"])
Fp.identifyModule(noModules, null)
ok("an app with no known modules names no module", noModules.moduleKey == null)
WorkflowExtension noMatch = new WorkflowExtension(kind: Fp.KIND_VALIDATOR)
noMatch.identity.addAll(["com.example.something.Entirely.Different"])
Fp.identifyModule(noMatch, scriptRunnerModules)
ok("an argument matching nothing names nothing", noMatch.moduleKey == null)

WorkflowExtension sparseModules = new WorkflowExtension(kind: Fp.KIND_CONDITION)
sparseModules.identity.add("com.example.workflow.UniqueCondition")
Fp.identifyModule(sparseModules, [null, "wrapper-com.example.workflow.UniqueCondition"])
check("a missing registered key does not hide the unique usable match",
    sparseModules.moduleKey, "wrapper-com.example.workflow.UniqueCondition")
WorkflowExtension conflictingModules = new WorkflowExtension(kind: Fp.KIND_CONDITION)
conflictingModules.identity.addAll(["com.example.workflow.UniqueCondition", "com.example.workflow.OtherCondition"])
Fp.identifyModule(conflictingModules,
    ["wrapper-com.example.workflow.UniqueCondition", "wrapper-com.example.workflow.OtherCondition"])
ok("two descriptor identities matching different modules leave the name unassigned",
    conflictingModules.moduleKey == null && conflictingModules.moduleKeySource == null)

/*
 * red before green: naming the module from the implementation class instead of
 * the argument would have to pick one of six, and on this instance the class
 * genuinely covers three of them.
 */
int coveredByTheClass = scriptRunnerModules.count { String key ->
    key == "script-condition" || key.contains("conditions.") || key.contains("validators.")
}
ok("the implementation class alone cannot single out a module", coveredByTheClass > 1)

/* ---- naming a module: the ways it can name the wrong one ----------------- */

/*
 * Adversarial review, 2026-08-27. The first version of this rule matched an
 * argument value ANYWHERE in a module key, with a floor of eight characters,
 * against the app's ENTIRE module list. Each of those three choices is a way to
 * be confidently wrong, and the case below is the one that would actually occur:
 * a validator configured on a system field, in an app that happens to own one
 * module named after the same word.
 *
 * The true module never competes, so "exactly one match" is satisfied and the
 * answer is still wrong. That is the failure this guards against.
 */
List<String> acmeWorkflowModules = ["assignee-sync-function", "field-required-validator"]

WorkflowExtension fieldValidator = new WorkflowExtension(kind: Fp.KIND_VALIDATOR,
    className: "com.acme.toolkit.FieldRequiredValidator")
fieldValidator.identity.addAll(Fp.identityArgs(new FakeArgs(args: [
    "class.name": "com.acme.toolkit.FieldRequiredValidator",
    "fieldsList": "assignee",
])))
Fp.identifyModule(fieldValidator, acmeWorkflowModules)
ok("a system field id never names a module",
    fieldValidator.moduleKey == null && fieldValidator.moduleKeySource == null)

/* the control: the rule as first written would have named the wrong module */
def matchAnywhereWithFloorOfEight = { String value, List<String> keys ->
    if (value == null || value.length() < 8) {
        return null
    }
    List<String> hits = keys.findAll { String k -> k.contains(value) }
    return hits.size() == 1 ? hits[0] : null
}
check("the control names a post function module for a validator",
    matchAnywhereWithFloorOfEight("assignee", acmeWorkflowModules), "assignee-sync-function")
ok("the shipped rule names nothing there",
    fieldValidator.moduleKey == null)

/* group and role names are the same vocabulary trap */
WorkflowExtension groupCondition = new WorkflowExtension(kind: Fp.KIND_CONDITION,
    className: "com.acme.toolkit.GroupCondition")
groupCondition.identity.addAll(Fp.identityArgs(new FakeArgs(args: [
    "groupName": "jira-administrators"])))
Fp.identifyModule(groupCondition, ["jira-administrators-gate-condition", "group-condition"])
ok("a group name never names a module", groupCondition.moduleKey == null)

/* anchoring: a value sitting at the front of an unrelated key is not a match */
WorkflowExtension frontMatch = new WorkflowExtension(kind: Fp.KIND_CONDITION)
frontMatch.identity.addAll(["com.acme.toolkit.Marker"])
Fp.identifyModule(frontMatch, ["com.acme.toolkit.Marker-and-more"])
ok("a namespaced value at the front of a key does not name it",
    frontMatch.moduleKey == null)
WorkflowExtension tailMatch = new WorkflowExtension(kind: Fp.KIND_CONDITION)
tailMatch.identity.addAll(["com.acme.toolkit.Marker"])
Fp.identifyModule(tailMatch, ["prefix-com.acme.toolkit.Marker"])
check("the same value at the end does", tailMatch.moduleKey, "prefix-com.acme.toolkit.Marker")

/* a whole inline script is neither identity material nor a performance problem */
String inlineScript = "issue.summary != null && issue.priority?.name == 'Blocker' " * 40
check("an inline script is not kept as identity material",
    Fp.identityArgs(new FakeArgs(args: ["condition": inlineScript])), [])

/* the length and namespace guards, stated directly */
ok("a namespaced identifier of real length qualifies",
    Fp.couldNameAModule("com.onresolve.scriptrunner.canned.jira.workflow.conditions.AllSubtasksResolvedCondition"))
ok("a flat word does not, however long", !Fp.couldNameAModule("supercalifragilistic"))
ok("a short namespaced value does not", !Fp.couldNameAModule("a.b.c"))
ok("a value starting with a dot does not", !Fp.couldNameAModule(".hidden.but.long.enough.value"))
ok("nothing does not", !Fp.couldNameAModule(null))

/* ---- what an app can do to workflows, versus what it does ---------------- */

/*
 * Measured on jira-test: 304 installed apps, twelve register a workflow module,
 * two have anything configured. The old report rendered the same empty sentence
 * in all 302 remaining cards, which made the ten apps in the middle state look
 * exactly like the 292 that cannot have an extension point at all.
 *
 * That middle state is the one a migration cares about. The capability is
 * installed and idle, so no usage report shows it, and an administrator can
 * switch it on the day after the assessment was signed off.
 */
check("an app with no workflow module has no capability to report",
    Fp.workflowCapability(0, 0, 0, false, false, 0), Fp.CAPABILITY_NONE)
check("modules registered and nothing configured is dormant, not absent",
    Fp.workflowCapability(12, 0, 0, false, false, 0), Fp.CAPABILITY_DORMANT)
check("one configured extension point makes it in use",
    Fp.workflowCapability(12, 0, 0, false, false, 1), Fp.CAPABILITY_IN_USE)
check("a single module is enough to be dormant",
    Fp.workflowCapability(1, 0, 0, false, false, 0), Fp.CAPABILITY_DORMANT)

/*
 * Configured entries win over the module count, even where the count is zero.
 * That combination is not hypothetical: an extension point attributed through
 * the implementation class belongs to an app whose module list may have been
 * unreadable, and reporting "no capability" over a measured entry would be a
 * worse answer than the inconsistency itself.
 */
check("a measured extension point is never overruled by a missing module list",
    Fp.workflowCapability(0, 0, 0, true, false, 3), Fp.CAPABILITY_IN_USE)

/* the three states are distinct, which is the whole point of the change */
ok("the three states are distinguishable",
    [Fp.CAPABILITY_NONE, Fp.CAPABILITY_DORMANT, Fp.CAPABILITY_IN_USE].unique().size() == 3)

/* red before green: one emptiness test cannot separate absent from dormant */
def emptyOrNot = { int modules, int configured -> configured > 0 ? "has" : "empty" }
ok("the control paints an app with twelve idle modules the same as one with none",
    emptyOrNot(12, 0) == emptyOrNot(0, 0) &&
    Fp.workflowCapability(12, 0, 0, false, false, 0) != Fp.workflowCapability(0, 0, 0, false, false, 0))

/* ---- OP-1463: the measured total gets its own column ----------------------- */

/* The split is shown exactly when the archive scan ran; the total always is. */
check("the Issue split is hidden without the archive scan", Fp.showIssueSplit(false), false)
check("the Issue split is shown with the archive scan", Fp.showIssueSplit(true), true)
check("the field table spans 9 columns without the split", Fp.fieldTableColumns(false), 9)
check("the field table spans 11 columns with the split", Fp.fieldTableColumns(true), 11)

/* The All cell follows issuesWithValueState and never invents a zero */
check("a measured total renders the number", Fp.issueTotalCell(Fp.MEASURED, 1234L, Locale.US), "1,234")
check("a measured zero stays a zero", Fp.issueTotalCell(Fp.MEASURED, 0L, Locale.US), "0")
ok("a disabled total renders off", Fp.issueTotalCell(Fp.DISABLED, null, Locale.US).contains(">off<"))
ok("a budgeted total renders n/m", Fp.issueTotalCell(Fp.BUDGET, null, Locale.US).contains(">n/m<"))
ok("a failed total renders err", Fp.issueTotalCell(Fp.ERROR, null, Locale.US).contains(">err<"))
ok("an unevaluated total renders n/e", Fp.issueTotalCell(Fp.NOT_EVALUATED, null, Locale.US).contains(">n/e<"))
ok("a measured state without a value renders err, not a zero",
    Fp.issueTotalCell(Fp.MEASURED, null, Locale.US).contains(">err<"))

ok("the All tooltip names the daily refresh",
    Fp.ISSUES_ALL_TITLE.contains("refreshed once a day"))
ok("the All tooltip names archived Issues and default values",
    Fp.ISSUES_ALL_TITLE.contains("archived Issues") && Fp.ISSUES_ALL_TITLE.contains("default values"))
ok("the Active tooltip explains the snapshot-minus-live subtraction",
    Fp.ISSUES_ACTIVE_TITLE.contains("All (daily snapshot) minus Archived (live count)"))

/* The field JSON carries the total and marks a disabled split as disabled */
CustomFieldFootprint splitOffField = new CustomFieldFootprint(
    id: "customfield_1", issuesWithValue: 5L, issuesWithValueState: Fp.MEASURED,
    issueSplitState: Fp.DISABLED)
Map<String, Object> splitOffMap = splitOffField.asMap()
check("field JSON carries the measured total", splitOffMap.get("issuesWithValue"), 5L)
check("field JSON marks the split disabled", splitOffMap.get("issueSplitState"), Fp.DISABLED)
ok("field JSON leaves the disabled split values null, not zero",
    splitOffMap.containsKey("activeIssuesWithValue") && splitOffMap.get("activeIssuesWithValue") == null &&
    splitOffMap.containsKey("archivedIssuesWithValue") && splitOffMap.get("archivedIssuesWithValue") == null)

/* Page export: an off pair never stands next to a measured total */
Map<String, Object> splitOffSummary = new LinkedHashMap<String, Object>(archiveParitySummary)
splitOffSummary.put("associationState", Fp.MEASURED)
splitOffSummary.put("issueFieldAssociations", 7L)
splitOffSummary.put("activeAssociationState", Fp.DISABLED)
splitOffSummary.put("archivedAssociationState", Fp.DISABLED)
String splitOffSummaryHtml = PageExport.renderSummary(splitOffSummary, Locale.US, false)
ok("page-export summary keeps the total without the split",
    splitOffSummaryHtml.contains("Issue-field associations - all"))
ok("page-export summary drops the off pair without the split",
    !splitOffSummaryHtml.contains("Issue-field associations - active") &&
    !splitOffSummaryHtml.contains("Issue-field associations - archived"))
ok("page-export summary keeps the pair with the split",
    PageExport.renderSummary(splitOffSummary, Locale.US, true).contains("Issue-field associations - active"))

Map<String, Object> splitOffAppRow = new LinkedHashMap<String, Object>(archiveParityAppRow)
splitOffAppRow.put("associationState", Fp.MEASURED)
splitOffAppRow.put("issueFieldAssociations", 7L)
splitOffAppRow.put("issueSplitState", Fp.DISABLED)
String splitOffAppsHtml = PageExport.renderApps(
    [splitOffAppRow], new DecisionRead(), new ExportOutcome(), Locale.US, false)
ok("page-export app table shows the total column without the split",
    splitOffAppsHtml.contains("Issue Associations - All") && splitOffAppsHtml.contains("<td><p>7</p></td>"))
ok("page-export app table drops the off pair without the split",
    !splitOffAppsHtml.contains("Issue Associations - Active / Archived") && !splitOffAppsHtml.contains("off / off"))

Map<String, Object> splitOffPayload = [
    report: [generatedAt: "now"], instance: [:],
    options: [includeArchived: false, issueCounts: true],
    summary: splitOffSummary, apps: [splitOffAppRow]
] as LinkedHashMap<String, Object>
String splitOffStorage = PageExport.render(splitOffPayload, new DecisionRead(), Locale.US).storage
ok("page export follows includeArchived=false from the options",
    splitOffStorage.contains("Issue Associations - All") &&
    !splitOffStorage.contains("Issue-field associations - active"))
splitOffPayload.put("options", [includeArchived: true, issueCounts: true])
ok("page export keeps the split for includeArchived=true",
    PageExport.render(splitOffPayload, new DecisionRead(), Locale.US).storage
        .contains("Issue Associations - Active / Archived"))

/* Endpoint wiring, parse-checked only: the closure itself cannot run offline */
ok("field table renders the All column from the measured total",
    endpointText.contains('${Fp.issueTotalCell(field.issuesWithValueState, field.issuesWithValue, numberLocale)}') &&
    endpointText.contains('title="${esc(Fp.ISSUES_ALL_TITLE)}">Issues \\u00B7 All</th>'))
ok("field table gates the split columns on Fp.showIssueSplit",
    endpointText.contains('if (Fp.showIssueSplit(includeArchived)) {'))
ok("field table placement row spans the computed column count",
    endpointText.contains('colspan="${Fp.fieldTableColumns(includeArchived)}"'))
ok("app cards gate the Active/Archived pair on Fp.showIssueSplit",
    (endpointText =~ /if \(Fp\.showIssueSplit\(includeArchived\)\) \{\s*html\.append\("""    <div class="metric">\s*<div class="metric-value">\$\{issueCounts && includeArchived \? num\(app\.activeIssueFieldAssociations\)/).find())
ok("summary cards gate the Active/Archived pair on Fp.showIssueSplit",
    (endpointText =~ /if \(Fp\.showIssueSplit\(includeArchived\)\) \{\s*html\.append\("""    <div class="summary-card">\s*<div class="summary-value">\$\{issueCounts && includeArchived \? num\(totalActiveIssueFieldAssociations\)/).find())
ok("summary cards show the total when the split is hidden",
    (endpointText =~ /\} else \{\s*html\.append\("""    <div class="summary-card">\s*<div class="summary-value">\$\{issueCounts \? num\(totalIssueFieldAssociations\)/).find() &&
    endpointText.contains('title="${esc(Fp.ISSUES_ALL_TITLE)}">Issue Associations \\u00B7 All</div>'))
ok("a disabled split is not overwritten by the total state",
    endpointText.contains('if (archivedFieldScanState == Fp.DISABLED) {'))

/* ---- OP-1602: a disabled workflow module is still a registered module ------ */

/*
 * Measured on Jira 11.3.12 with one active app's workflow condition disabled:
 * workflowModules went from 4 to 3, readErrors stayed 0 and no diagnostic said why.
 * Bytecode of jira-core 10.3.19 and 11.3.8: getImplementationClass() only reads a
 * field, enabled() sets it, disabled() clears it. A null from that getter is therefore
 * the ordinary state of a disabled module and tells nothing about whether the module
 * exists, so it cannot be the type test as well.
 *
 * The descriptors are real classes rather than Expandos on purpose: the recognition
 * reads the declared method, and an Expando closure is not one.
 */
class FakeWorkflowModule {
    Class impl
    Throwable failure
    int reads = 0
    Class getImplementationClass() {
        reads++
        if (failure != null) {
            throw failure
        }
        return impl
    }
}

class FakeWebResourceModule {
    int reads = 0
    Class getModuleClass() {
        reads++
        return String
    }
}

/* Same name, wrong shape: an unrelated descriptor answering with something else. */
class FakeLookalikeModule {
    int reads = 0
    String getImplementationClass() {
        reads++
        return "com.acme.NotAClass"
    }
}

class FakeEnablementSource {
    Object answer
    int reads = 0
    boolean isPluginModuleEnabled(String completeKey) {
        reads++
        if (answer instanceof Throwable) {
            throw (Throwable) answer
        }
        return (boolean) answer
    }
}

/* Probes for the classes below. Module implementation classes only need distinct names. */
class Op1602ConditionA { }
class Op1602ConditionB { }
class Op1602ConditionC { }

class FakeCensusModule extends FakeWorkflowModule {
    String key
    String completeKey
    Class moduleClass
    Class getModuleClass() { return moduleClass }
}

class FakeCensusWebModule {
    String key
    String completeKey
    Class moduleClass
    Throwable keyFailure
    Throwable moduleClassFailure
    String getKey() {
        if (keyFailure != null) {
            throw keyFailure
        }
        return key
    }
    Class getModuleClass() {
        if (moduleClassFailure != null) {
            throw moduleClassFailure
        }
        return moduleClass
    }
}

class FakeCensusPlugin {
    String key
    String name
    List descriptors = []
    Throwable failure
    List getModuleDescriptors() {
        if (failure != null) {
            throw failure
        }
        return descriptors
    }
}

class FakeStates {
    Map<String, Object> states = [:]
    List<String> reads = []
    boolean isPluginModuleEnabled(String completeKey) {
        reads.add(completeKey)
        Object state = states.get(completeKey)
        if (state instanceof Throwable) {
            throw (Throwable) state
        }
        return (boolean) state
    }
}

/* A closure of its own: the script body already sits close to the JVM's 64 KB method limit. */
def op1602Section = {

List<String> op1602SetupFailures = []
def soft = { String step, Closure body ->
    try {
        return body.call()
    } catch (Throwable error) {
        op1602SetupFailures << (step + ": " + error.getClass().getSimpleName())
        return null
    }
}
/* One assertion, isolated, so a missing member fails that assertion and nothing else. */
def t = { String name, Closure actual, Object expected ->
    try {
        check(name, actual.call(), expected)
    } catch (Throwable error) {
        failed++
        String message = String.valueOf(error.getMessage())
        failures << (name + "\n     threw   : " + error.getClass().getSimpleName() + ": " +
            message.substring(0, Math.min(120, message.length())))
    }
}
def newApp = { String key -> new AppFootprint(pluginKey: key, displayName: key, enabled: true) }
def register = { AppFootprint target, List reads, String moduleKey, Boolean enabled,
                 Class impl = null, Throwable failure = null ->
    Object descriptor = new FakeWorkflowModule(impl: impl, failure: failure)
    return soft("register " + moduleKey) {
        Object read = Fp.readWorkflowModule(descriptor, target.pluginKey, moduleKey,
            target.pluginKey + ":" + moduleKey, enabled)
        reads.add(read)
        target.recordWorkflowModule(read)
        return read
    }
}
def scan = { List apps, List reads, List extensions, Map factory = [:],
             Set unreadLists = new HashSet(), boolean walkComplete = true ->
    List<String> pluginKeys = apps.collect { it.pluginKey }
    soft("attribute") {
        Fp.attributeExtensions(extensions, pluginKeys, factory, reads, unreadLists)
    }
    for (AppFootprint target : apps) {
        target.workflowExtensions.addAll(extensions.findAll { it.ownerPluginKey == target.pluginKey })
        if (unreadLists.contains(target.pluginKey)) {
            soft("unread list") { target.workflowModuleListUnread = true }
        }
    }
    soft("open positions") { Fp.markOpenPositions(apps, extensions, walkComplete) }
    for (AppFootprint target : apps) {
        target.finish()
    }
}
def classOnly = { Class impl -> new WorkflowExtension(kind: Fp.KIND_CONDITION,
    workflowName: "WF", scope: "Transition", transitionId: 11, transitionName: "Start",
    chain: "conditions", position: 1, chainLength: 1, className: impl.getName()) }

/* -- the measured case: four modules, one disabled ---------------------------- */

List op1602Reads = []
AppFootprint measuredApp = newApp("com.acme.app")
register(measuredApp, op1602Reads, "function-a", Boolean.TRUE, Op1602ConditionA)
register(measuredApp, op1602Reads, "function-b", Boolean.TRUE, Op1602ConditionB)
register(measuredApp, op1602Reads, "validator-c", Boolean.TRUE, Op1602ConditionC)
Object measuredDisabled = register(measuredApp, op1602Reads, "condition-d", Boolean.FALSE)
scan([measuredApp], op1602Reads, [])
t("a disabled module without a class stays registered: 4, not 3",
    { measuredApp.workflowModuleKeys.size() }, 4)
t("and it is named among the module keys",
    { measuredApp.workflowModuleKeys.contains("condition-d") }, true)
t("the enabled modules are counted apart", { measuredApp.workflowModulesEnabled }, 3)
t("the disabled module is counted apart", { measuredApp.workflowModulesDisabled }, 1)
t("no module is of unknown state", { measuredApp.workflowModulesUnknown }, 0)
t("a disabled module is an observation with its own code",
    { measuredDisabled.codes() }, ["DISABLED_MODULE_CLASS_UNAVAILABLE"])
t("a disabled module raises no read error", { measuredApp.diagnosticCount }, 0)
t("a mixed app without configuration stays dormant",
    { measuredApp.workflowCapability }, "Dormant")
t("the JSON footprint counts the registered modules",
    { measuredApp.asMap(false).footprint.workflowModules }, 4)
t("the JSON footprint carries the enabled count",
    { measuredApp.asMap(false).footprint.workflowModulesEnabled }, 3)
t("the JSON footprint carries the disabled count",
    { measuredApp.asMap(false).footprint.workflowModulesDisabled }, 1)
t("the JSON footprint carries the unknown count",
    { measuredApp.asMap(false).footprint.workflowModulesUnknown }, 0)
t("the JSON footprint names the module and the reason",
    { measuredApp.asMap(false).footprint.workflowModuleDiagnostics.collect {
        it.module + " " + it.code + " " + it.kind } },
    ["com.acme.app:condition-d DISABLED_MODULE_CLASS_UNAVAILABLE OBSERVATION"])

/* -- recognition is by descriptor, and nothing is read twice ------------------- */

FakeWebResourceModule webResource = new FakeWebResourceModule()
t("a descriptor without the getter is not a workflow module",
    { Fp.readWorkflowModule(webResource, "p", "web", "p:web", Boolean.TRUE) }, null)
FakeLookalikeModule lookalike = new FakeLookalikeModule()
t("a getter that cannot answer with a class is not the workflow getter",
    { Fp.readWorkflowModule(lookalike, "p", "x", "p:x", Boolean.TRUE) }, null)
t("and it is not called to find out", { lookalike.reads }, 0)
FakeWorkflowModule onceOnly = new FakeWorkflowModule(impl: Op1602ConditionA)
t("the class is read", {
    Fp.readWorkflowModule(onceOnly, "p", "m", "p:m", Boolean.TRUE).className
}, Op1602ConditionA.getName())
t("exactly once", { onceOnly.reads }, 1)
FakeEnablementSource enablementOnce = new FakeEnablementSource(answer: Boolean.FALSE)
List<String> enablementSink = []
t("enablement is read as it is", {
    Fp.readModuleEnablement(enablementOnce, "p:m", enablementSink)
}, Boolean.FALSE)
t("exactly once as well", { enablementOnce.reads }, 1)
t("and a clean read leaves no diagnostic", { enablementSink.size() }, 0)

/* The old path, kept as the control. safeCall answers null for both of these. */
def controlOldPath = { Object descriptor -> Fp.safeCall(descriptor, "getImplementationClass") }
FakeWorkflowModule nullGetter = new FakeWorkflowModule()
FakeWorkflowModule throwingGetter = new FakeWorkflowModule(failure: new IllegalStateException("boom"))
ok("red before green: the control cannot tell a null getter from a throwing one",
    controlOldPath(nullGetter) == null && controlOldPath(throwingGetter) == null)
t("the module read can", {
    Fp.readWorkflowModule(nullGetter, "p", "m", "p:m", Boolean.FALSE).codes() !=
        Fp.readWorkflowModule(throwingGetter, "p", "m", "p:m", Boolean.FALSE).codes()
}, true)
ok("the endpoint no longer reads the class through safeCall",
    !endpointText.contains('Fp.safeCall(descriptor, "getImplementationClass")'))
ok("the endpoint reads the workflow module through the classifier",
    endpointText.contains('Fp.readWorkflowModule(descriptor, app.pluginKey, module.key,'))
ok("the endpoint reads the enablement through the shared helper",
    endpointText.contains('Fp.readModuleEnablement(pluginAccessor, module.completeKey, app.diagnostics)'))

List disabledWithClassReads = []
AppFootprint disabledWithClassApp = newApp("com.acme.disabled-class")
Object disabledWithClass = register(disabledWithClassApp, disabledWithClassReads, "condition",
    Boolean.FALSE, Op1602ConditionA)
WorkflowExtension disabledWithClassPosition = classOnly(Op1602ConditionA)
scan([disabledWithClassApp], disabledWithClassReads, [disabledWithClassPosition])
t("a disabled module that does deliver a class has nothing to report",
    { disabledWithClass.codes() }, [])
t("and that class still proves the app",
    { disabledWithClassPosition.ownerPluginKey }, "com.acme.disabled-class")

/* -- enabled + null, getter throws, enablement unreadable ---------------------- */

List enabledNullReads = []
AppFootprint enabledNullApp = newApp("com.acme.enabled-null")
Object enabledNull = register(enabledNullApp, enabledNullReads, "condition", Boolean.TRUE)
scan([enabledNullApp], enabledNullReads, [])
t("enabled without a class has its own code",
    { enabledNull.codes() }, ["ENABLED_MODULE_CLASS_UNAVAILABLE"])
t("it stays a registered module, never a zero",
    { enabledNullApp.workflowModuleKeys }, ["condition"])
t("and it counts as enabled", { enabledNullApp.workflowModulesEnabled }, 1)
t("it is reported", {
    enabledNullApp.diagnostics.size() == 1 &&
        enabledNullApp.diagnostics[0].contains("ENABLED_MODULE_CLASS_UNAVAILABLE") &&
        enabledNullApp.diagnostics[0].contains("com.acme.enabled-null:condition")
}, true)
t("and it reaches the JSON as an incomplete read",
    { enabledNullApp.asMap(false).footprint.workflowModuleDiagnostics*.kind }, ["INCOMPLETE"])

List disabledThrowReads = []
AppFootprint disabledThrowApp = newApp("com.acme.disabled-throw")
Object disabledThrow = register(disabledThrowApp, disabledThrowReads, "condition", Boolean.FALSE,
    null, new IllegalStateException("broken lookup"))
scan([disabledThrowApp], disabledThrowReads, [])
t("a throwing getter is a read failure even on a disabled module",
    { disabledThrow.codes() }, ["MODULE_IMPLEMENTATION_READ_FAILED"])
t("and it raises a read error", { disabledThrowApp.diagnosticCount }, 1)
t("naming the module and the cause", {
    disabledThrowApp.diagnostics[0].contains("com.acme.disabled-throw:condition") &&
        disabledThrowApp.diagnostics[0].contains("broken lookup")
}, true)
t("the module stays registered", { disabledThrowApp.workflowModulesDisabled }, 1)
t("and the JSON kind is a read error",
    { disabledThrowApp.asMap(false).footprint.workflowModuleDiagnostics*.kind }, ["READ_ERROR"])

FakeEnablementSource brokenEnablement = new FakeEnablementSource(
    answer: new IllegalArgumentException("no such module"))
List<String> brokenEnablementSink = []
t("an enablement read that throws answers null, not false",
    { Fp.readModuleEnablement(brokenEnablement, "p:m", brokenEnablementSink) }, null)
t("and it is noted against the module", {
    brokenEnablementSink.size() == 1 && brokenEnablementSink[0].contains("p:m")
}, true)

List unknownStateReads = []
AppFootprint unknownStateApp = newApp("com.acme.unknown-state")
Object unknownNull = register(unknownStateApp, unknownStateReads, "condition", null)
Object unknownWithClass = register(unknownStateApp, unknownStateReads, "validator", null, Op1602ConditionA)
scan([unknownStateApp], unknownStateReads, [])
t("unknown state and no class carries both reasons", { unknownNull.codes() },
    ["MODULE_ENABLEMENT_UNAVAILABLE", "MODULE_CLASS_UNAVAILABLE_ENABLEMENT_UNKNOWN"])
t("unknown state with a read class keeps the class",
    { unknownWithClass.className }, Op1602ConditionA.getName())
t("and carries the enablement reason alone",
    { unknownWithClass.codes() }, ["MODULE_ENABLEMENT_UNAVAILABLE"])
t("both count as unknown", { unknownStateApp.workflowModulesUnknown }, 2)
t("and neither as enabled or disabled",
    { unknownStateApp.workflowModulesEnabled + unknownStateApp.workflowModulesDisabled }, 0)

/* -- capability ---------------------------------------------------------------- */

List dormantReads = []
AppFootprint dormantApp = newApp("com.acme.dormant")
register(dormantApp, dormantReads, "condition", Boolean.TRUE, Op1602ConditionA)
scan([dormantApp], dormantReads, [])
t("a proven enabled module and no usage is dormant",
    { dormantApp.workflowCapability }, "Dormant")

List dormantUnknownReads = []
AppFootprint dormantUnknownApp = newApp("com.acme.dormant-unknown")
register(dormantUnknownApp, dormantUnknownReads, "condition", Boolean.TRUE, Op1602ConditionA)
register(dormantUnknownApp, dormantUnknownReads, "validator", null, Op1602ConditionB)
scan([dormantUnknownApp], dormantUnknownReads, [])
t("a second module of unknown state does not undo the proof of a first",
    { dormantUnknownApp.workflowCapability }, "Dormant")

List disabledOnlyReads = []
AppFootprint disabledOnlyApp = newApp("com.acme.disabled-only")
register(disabledOnlyApp, disabledOnlyReads, "condition", Boolean.FALSE)
register(disabledOnlyApp, disabledOnlyReads, "validator", Boolean.FALSE)
scan([disabledOnlyApp], disabledOnlyReads, [])
t("all modules proven disabled has a state of its own, never None",
    { disabledOnlyApp.workflowCapability }, "Disabled modules only")
t("and that state keeps its modules", { disabledOnlyApp.workflowModuleKeys.size() }, 2)
ok("the five capability states stay distinguishable", ["None", "Dormant", "In use",
    "Disabled modules only", "Unknown"].unique().size() == 5)
t("the constant carries that name", { Fp.CAPABILITY_DISABLED_ONLY }, "Disabled modules only")
t("and so does the other new one", { Fp.CAPABILITY_UNKNOWN }, "Unknown")

List disabledUnknownReads = []
AppFootprint disabledUnknownApp = newApp("com.acme.disabled-unknown")
register(disabledUnknownApp, disabledUnknownReads, "condition", Boolean.FALSE)
register(disabledUnknownApp, disabledUnknownReads, "validator", null)
scan([disabledUnknownApp], disabledUnknownReads, [])
t("an unreadable state that could prove an enabled module means Unknown",
    { disabledUnknownApp.workflowCapability }, "Unknown")

List listFailureReads = []
AppFootprint listFailureApp = newApp("com.acme.list-failure")
scan([listFailureApp], listFailureReads, [], [:], new HashSet(["com.acme.list-failure"]))
t("an unreadable module list is Unknown, never None",
    { listFailureApp.workflowCapability }, "Unknown")

List walkFailureReads = []
AppFootprint walkFailureApp = newApp("com.acme.walk-failure")
register(walkFailureApp, walkFailureReads, "condition", Boolean.TRUE, Op1602ConditionA)
scan([walkFailureApp], walkFailureReads, [], [:], new HashSet(), false)
t("a workflow that could not be walked leaves dormant unproven",
    { walkFailureApp.workflowCapability }, "Unknown")
List walkFailureNoneReads = []
AppFootprint walkFailureNoneApp = newApp("com.acme.walk-failure-none")
scan([walkFailureNoneApp], walkFailureNoneReads, [], [:], new HashSet(), false)
t("but an app with a read, empty module list still has no capability",
    { walkFailureNoneApp.workflowCapability }, "None")

List positiveReads = []
AppFootprint positiveApp = newApp("com.acme.positive")
register(positiveApp, positiveReads, "post-function", Boolean.FALSE)
WorkflowExtension positiveKey = new WorkflowExtension(kind: Fp.KIND_POST_FUNCTION,
    fullModuleKey: "com.acme.positivepost-function", className: "com.acme.positive.Gone")
scan([positiveApp], positiveReads, [positiveKey])
t("a positive reference wins over the disabled flag",
    { positiveApp.workflowCapability }, "In use")
t("and it is attributed by its key", { positiveKey.ownerPluginKey }, "com.acme.positive")

List positiveUnknownReads = []
AppFootprint positiveUnknownApp = newApp("com.acme.positive-unknown")
register(positiveUnknownApp, positiveUnknownReads, "post-function", null)
WorkflowExtension positiveUnknownKey = new WorkflowExtension(kind: Fp.KIND_POST_FUNCTION,
    fullModuleKey: "com.acme.positive-unknownpost-function")
scan([positiveUnknownApp], positiveUnknownReads, [positiveUnknownKey])
t("a positive reference wins over an unknown state as well",
    { positiveUnknownApp.workflowCapability }, "In use")

/* -- attribution: who may contest a read class ------------------------------- */

// Pass an incomplete read record directly to attribution, not a fabricated Plugin.
(['', null] as List<String>).each { String absentKey ->
    String pluginKey = 'com.acme.partial-descriptor'
    WorkflowModuleRead read = new WorkflowModuleRead(pluginKey: pluginKey, moduleKey: absentKey,
        className: Op1602ConditionA.name, enabled: Boolean.TRUE)
    WorkflowExtension position = classOnly(Op1602ConditionA)
    position.identity.add('com.acme.workflow.ConfiguredCondition')
    Fp.attributeExtensions([position], [pluginKey], Collections.<String, String>emptyMap(), [read],
        Collections.<String>emptyList())
    check('a missing module key leaves the proven class owner without inventing a key',
        [position.ownerPluginKey, position.moduleKey, position.attribution], [pluginKey, null, Fp.BY_MODULE_CLASS])
}

List rivalDisabledReads = []
AppFootprint classOwner = newApp("com.acme.owner")
AppFootprint disabledRival = newApp("com.acme.disabled-rival")
register(classOwner, rivalDisabledReads, "condition", Boolean.TRUE, Op1602ConditionA)
register(disabledRival, rivalDisabledReads, "condition", Boolean.FALSE)
WorkflowExtension keptPosition = classOnly(Op1602ConditionA)
scan([classOwner, disabledRival], rivalDisabledReads, [keptPosition])
t("a disabled-only app is no competitor of a unique class owner",
    { keptPosition.ownerPluginKey }, "com.acme.owner")
t("the position stays a class match", { keptPosition.attribution }, Fp.BY_MODULE_CLASS)
t("the owner counts it", { classOwner.extensionPointCount }, 1)
t("the disabled app does not", { disabledRival.extensionPointCount }, 0)
t("the disabled app stays disabled-only",
    { disabledRival.workflowCapability }, "Disabled modules only")
t("nothing is open", { Fp.groupOpenPositions([keptPosition]).size() }, 0)

List rivalEnabledReads = []
AppFootprint contestedOwner = newApp("com.acme.owner")
AppFootprint enabledRival = newApp("com.acme.enabled-rival")
register(contestedOwner, rivalEnabledReads, "condition", Boolean.TRUE, Op1602ConditionA)
register(enabledRival, rivalEnabledReads, "condition", Boolean.TRUE)
WorkflowExtension contested = classOnly(Op1602ConditionA)
scan([contestedOwner, enabledRival], rivalEnabledReads, [contested])
t("enabled without a class stays a competitor: the position opens",
    { contested.ownerPluginKey }, null)
t("with the catalog reason", { contested.openReason }, "WORKFLOW_CLASS_CATALOG_INCOMPLETE")
t("and both possible owners named", { contested.openCandidates },
    ["com.acme.enabled-rival", "com.acme.owner"])
t("dropped from the former owner's numbers", { contestedOwner.extensionPointCount }, 0)
t("and from the rival's", { enabledRival.extensionPointCount }, 0)
t("which leaves the former owner's verdict open, not dormant",
    { contestedOwner.workflowCapability }, "Unknown")
t("and the rival's", { enabledRival.workflowCapability }, "Unknown")
t("the app knows it is a candidate", { contestedOwner.openWorkflowPositions }, 1)

/* The old rule as the control: first class owner wins, whatever else was unread. */
ok("red before green: the control keeps the owner where a competitor is unread",
    { Map<String, String> first = [(Op1602ConditionA.getName()): "com.acme.owner"]
      WorkflowExtension control = classOnly(Op1602ConditionA)
      Fp.resolveOwner(control, ["com.acme.owner", "com.acme.enabled-rival"], first, [:])
      control.ownerPluginKey == "com.acme.owner" }.call())

List rivalThrowReads = []
AppFootprint throwOwner = newApp("com.acme.owner")
AppFootprint throwRival = newApp("com.acme.throw-rival")
register(throwOwner, rivalThrowReads, "condition", Boolean.TRUE, Op1602ConditionA)
register(throwRival, rivalThrowReads, "condition", Boolean.FALSE, null, new IllegalStateException("x"))
WorkflowExtension contestedByFailure = classOnly(Op1602ConditionA)
scan([throwOwner, throwRival], rivalThrowReads, [contestedByFailure])
t("a failed read competes even on a disabled module",
    { contestedByFailure.openCandidates }, ["com.acme.owner", "com.acme.throw-rival"])

List rivalUnknownReads = []
AppFootprint unknownOwner = newApp("com.acme.owner")
AppFootprint unknownRival = newApp("com.acme.unknown-rival")
register(unknownOwner, rivalUnknownReads, "condition", Boolean.TRUE, Op1602ConditionA)
register(unknownRival, rivalUnknownReads, "condition", null)
WorkflowExtension contestedByUnknown = classOnly(Op1602ConditionA)
scan([unknownOwner, unknownRival], rivalUnknownReads, [contestedByUnknown])
t("an unknown state without a class competes too", { contestedByUnknown.ownerPluginKey }, null)

List rivalListReads = []
AppFootprint listOwner = newApp("com.acme.owner")
AppFootprint listRival = newApp("com.acme.list-rival")
register(listOwner, rivalListReads, "condition", Boolean.TRUE, Op1602ConditionA)
WorkflowExtension contestedByList = classOnly(Op1602ConditionA)
scan([listOwner, listRival], rivalListReads, [contestedByList], [:], new HashSet(["com.acme.list-rival"]))
t("an unread module list competes too",
    { contestedByList.openCandidates }, ["com.acme.list-rival", "com.acme.owner"])

List selfReads = []
AppFootprint selfOwner = newApp("com.acme.self")
register(selfOwner, selfReads, "condition", Boolean.TRUE, Op1602ConditionA)
register(selfOwner, selfReads, "validator", Boolean.TRUE)
WorkflowExtension selfPosition = classOnly(Op1602ConditionA)
scan([selfOwner], selfReads, [selfPosition])
t("an app does not contest its own class", { selfPosition.ownerPluginKey }, "com.acme.self")

List twoReaderReads = []
AppFootprint readerOne = newApp("com.acme.one")
AppFootprint readerTwo = newApp("com.acme.two")
register(readerOne, twoReaderReads, "condition", Boolean.TRUE, Op1602ConditionA)
register(readerTwo, twoReaderReads, "condition", Boolean.TRUE, Op1602ConditionA)
WorkflowExtension twoReaders = classOnly(Op1602ConditionA)
scan([readerOne, readerTwo], twoReaderReads, [twoReaders])
t("a class read by two apps has no owner", { twoReaders.ownerPluginKey }, null)
t("the reason says it is ambiguous", { twoReaders.openReason }, "OWNERSHIP_AMBIGUOUS")
t("and it names both", { twoReaders.openCandidates }, ["com.acme.one", "com.acme.two"])

/* -- what must not move: key, prefix and factory attribution ------------------- */

List keyAttributionReads = []
AppFootprint keyedApp = newApp("com.acme.keyed")
AppFootprint keyRival = newApp("com.acme.key-rival")
register(keyedApp, keyAttributionReads, "post-function", Boolean.FALSE)
register(keyRival, keyAttributionReads, "condition", Boolean.TRUE)
WorkflowExtension exactKey = new WorkflowExtension(kind: Fp.KIND_POST_FUNCTION,
    fullModuleKey: "com.acme.keyedpost-function", className: "com.acme.keyed.Gone")
WorkflowExtension prefixOnly = new WorkflowExtension(kind: Fp.KIND_POST_FUNCTION,
    fullModuleKey: "com.acme.keyedremoved-function")
scan([keyedApp, keyRival], keyAttributionReads, [exactKey, prefixOnly])
t("a key attribution ignores a competitor", { exactKey.ownerPluginKey }, "com.acme.keyed")
t("and stays a key match", { exactKey.attribution }, Fp.BY_MODULE_KEY)
t("the longest prefix keeps its owner as well", { prefixOnly.ownerPluginKey }, "com.acme.keyed")
t("neither is open", { exactKey.openReason == null && prefixOnly.openReason == null }, true)

List factoryReads = []
AppFootprint factoryApp = newApp("com.acme.factory")
WorkflowExtension factoryPosition = new WorkflowExtension(kind: Fp.KIND_CONDITION,
    className: "com.atlassian.jira.plugin.workflow.WorkflowPluginConditionFactory")
scan([factoryApp], factoryReads, [factoryPosition],
    ["com.atlassian.jira.plugin.workflow.WorkflowPluginConditionFactory": "com.acme.factory"])
t("the factory fallback still attributes", { factoryPosition.ownerPluginKey }, "com.acme.factory")

({ ->
    String factoryClass = "com.atlassian.jira.plugin.workflow.WorkflowPluginConditionFactory"
    AppFootprint indexedFactory = newApp("com.acme.indexed-factory")
    AppFootprint unreadPlugin = newApp("com.acme.unread")
    WorkflowExtension contestedFactory = new WorkflowExtension(kind: Fp.KIND_CONDITION, className: factoryClass)
    scan([indexedFactory, unreadPlugin], [], [contestedFactory],
        [(factoryClass): indexedFactory.pluginKey], new HashSet<String>([unreadPlugin.pluginKey]))
    check.call("an unread module catalog can contest a factory-only owner",
        contestedFactory.openReason, Fp.OPEN_CLASS_CATALOG_INCOMPLETE)
    check.call("the factory fallback and unread catalog are both reported as possible owners",
        contestedFactory.openCandidates, [indexedFactory.pluginKey, unreadPlugin.pluginKey])

    List<WorkflowModuleRead> frameworkReads = []
    AppFootprint frameworkPlugin = newApp("com.acme.framework")
    register(frameworkPlugin, frameworkReads, "legacy-condition", Boolean.TRUE, String)
    register(frameworkPlugin, frameworkReads, "other-legacy-condition", Boolean.TRUE, groovy.lang.Closure)
    List<WorkflowExtension> frameworkPositions = [classOnly(String), classOnly(groovy.lang.Closure)]
    scan([frameworkPlugin], frameworkReads, frameworkPositions)
    check.call("Java and Groovy framework classes cannot prove a workflow owner",
        frameworkPositions.collect { WorkflowExtension position -> position.openReason },
        [Fp.OPEN_NOT_PROVEN, Fp.OPEN_NOT_PROVEN])
    check.call("framework class reads do not inflate app usage", frameworkPlugin.extensionPointCount, 0)
}).call()

List namedReads = []
AppFootprint namedApp = newApp("com.acme.named")
register(namedApp, namedReads, "prefix-com.acme.canned.DisabledThing", Boolean.FALSE)
register(namedApp, namedReads, "condition", Boolean.TRUE, Op1602ConditionB)
WorkflowExtension namedByArgument = classOnly(Op1602ConditionB)
namedByArgument.identity.add("com.acme.canned.DisabledThing")
scan([namedApp], namedReads, [namedByArgument])
t("a disabled module can still be named behind an entry", { namedByArgument.moduleKey },
    "prefix-com.acme.canned.DisabledThing")

/* -- a position with no owner no longer vanishes -------------------------------- */

List gapReads = []
AppFootprint gapApp = newApp("com.acme.gap")
AppFootprint gapClassApp = newApp("com.acme.class")
register(gapApp, gapReads, "condition", Boolean.FALSE)
register(gapClassApp, gapReads, "condition", Boolean.TRUE, Op1602ConditionA)
WorkflowExtension orphanOne = new WorkflowExtension(kind: Fp.KIND_CONDITION, workflowName: "WF 1",
    scope: "Transition", transitionId: 11, transitionName: "Start", chain: "conditions",
    position: 1, chainLength: 1, className: "com.acme.gone.Condition")
WorkflowExtension orphanTwo = new WorkflowExtension(kind: Fp.KIND_VALIDATOR, workflowName: "WF 2",
    scope: "Transition", transitionId: 21, transitionName: "Done", chain: "validators",
    position: 2, chainLength: 2, className: "com.acme.gone.Condition")
List<WorkflowExtension> orphans = [orphanOne, orphanTwo]
scan([gapApp, gapClassApp], gapReads, orphans)
t("an unknown class stays without an owner", { orphanOne.ownerPluginKey }, null)
t("it is open because a class could not be read",
    { orphanOne.openReason }, "WORKFLOW_CLASS_CATALOG_INCOMPLETE")
t("a disabled module could own it, and is named as such",
    { orphanOne.openDisabledCandidates }, ["com.acme.gap"])
t("without making it a contender", { orphanOne.openCandidates }, [])
t("so a disabled-only app keeps its verdict",
    { gapApp.workflowCapability }, "Disabled modules only")
t("and the app reading another class stays out of it",
    { gapClassApp.workflowCapability }, "Dormant")
t("it stays out of every app's numbers",
    { gapApp.extensionPointCount + gapClassApp.extensionPointCount }, 0)
t("two positions of one class form one group",
    { Fp.groupOpenPositions(orphans).size() }, 1)
t("the group counts them", { Fp.groupOpenPositions(orphans)[0].positions }, 2)
t("the total is available as a single number", { Fp.openPositionTotal(Fp.groupOpenPositions(orphans)) }, 2)
t("the group names the class", { Fp.groupOpenPositions(orphans)[0].evidence }, "com.acme.gone.Condition")
t("the group names the kinds", { Fp.groupOpenPositions(orphans)[0].kinds },
    [Fp.KIND_CONDITION, Fp.KIND_VALIDATOR])
t("the group counts the workflows", { Fp.groupOpenPositions(orphans)[0].workflows }, 2)
t("the group shows where", { Fp.groupOpenPositions(orphans)[0].examples[0].contains("WF 1") }, true)
t("an entry listing is not cut when it fits",
    { Fp.groupOpenPositions(orphans)[0].examplesTruncated }, false)

List<WorkflowExtension> manyOrphans = (1..40).collect { int index ->
    new WorkflowExtension(kind: Fp.KIND_POST_FUNCTION, workflowName: "WF " + index,
        className: "com.acme.gone.Function") }
soft("open reason") { manyOrphans.each { it.openReason = "OWNER_NOT_PROVEN" } }
t("a long list keeps its exact count",
    { Fp.groupOpenPositions(manyOrphans)[0].positions }, 40)
t("cuts its examples", { Fp.groupOpenPositions(manyOrphans)[0].examples.size() < 40 }, true)
t("and says that it did", { Fp.groupOpenPositions(manyOrphans)[0].examplesTruncated }, true)

List noGapReads = []
AppFootprint noGapApp = newApp("com.acme.nogap")
register(noGapApp, noGapReads, "condition", Boolean.TRUE, Op1602ConditionA)
WorkflowExtension nativePosition = new WorkflowExtension(kind: Fp.KIND_POST_FUNCTION,
    className: "com.atlassian.jira.workflow.function.issue.UpdateIssueStatusFunction")
WorkflowExtension blankPosition = new WorkflowExtension(kind: Fp.KIND_POST_FUNCTION, type: "class")
scan([noGapApp], noGapReads, [nativePosition, blankPosition])
t("a class no app read and no gap could explain says so",
    { nativePosition.openReason }, "OWNER_NOT_PROVEN")
t("with no candidates", { nativePosition.openCandidates + nativePosition.openDisabledCandidates }, [])
t("an entry with no class at all is listed too", { blankPosition.openReason }, "OWNER_NOT_PROVEN")
t("under what it does show",
    { Fp.groupOpenPositions([blankPosition])[0].evidence }, "type: class")

/* -- the visible output ---------------------------------------------------------- */

t("the section names the app, the module and the reason", {
    String section = Fp.workflowAttributionHtml([measuredApp], [], true, Locale.ENGLISH)
    section.contains("com.acme.app") && section.contains("com.acme.app:condition-d") &&
        section.contains("Disabled") && section.contains("DISABLED_MODULE_CLASS_UNAVAILABLE")
}, true)
t("the section lists the open positions and their count", {
    String section = Fp.workflowAttributionHtml([], Fp.groupOpenPositions(orphans), true, Locale.ENGLISH)
    section.contains("com.acme.gone.Condition") && section.contains("WORKFLOW_CLASS_CATALOG_INCOMPLETE") &&
        section.contains("com.acme.gap") && section.contains(">2<")
}, true)
t("nothing to say renders nothing",
    { Fp.workflowAttributionHtml([dormantApp], [], true, Locale.ENGLISH) }, "")
t("the section escapes what it prints", {
    AppFootprint hostile = newApp("<b>key")
    hostile.displayName = "<b>name"
    Fp.workflowAttributionHtml([hostile], [[evidence: "<i>class", reason: "OWNER_NOT_PROVEN",
        positions: 1, kinds: ["<k>"], workflows: 1, candidates: ["<c>"],
        disabledCandidates: [], examples: ["<e>"], examplesTruncated: false]], true,
        Locale.ENGLISH).contains("&lt;i&gt;class")
}, true)
t("the section does not claim an exact count over an incomplete walk", {
    Fp.workflowAttributionHtml([], Fp.groupOpenPositions(orphans), false, Locale.ENGLISH)
        .contains("lower bound")
}, true)
t("the card explains a disabled-only app without calling it dormant", {
    String note = Fp.capabilityNote(disabledOnlyApp, Locale.ENGLISH)
    note.contains("disabled") && !note.toLowerCase(Locale.ROOT).contains("dormant capability")
}, true)
t("the card keeps the dormant sentence", {
    Fp.capabilityNote(dormantApp, Locale.ENGLISH).startsWith("Dormant capability.")
}, true)
AppFootprint unreadReport = newApp("com.acme.unread")
unreadReport.workflowModuleListUnread = true
unreadReport.workflowModulesUnknown = 2
unreadReport.openWorkflowPositions = 3
unreadReport.workflowWalkIncomplete = true
unreadReport.workflowCapability = Fp.CAPABILITY_UNKNOWN
String unreadNote = Fp.capabilityNote(unreadReport, Locale.ENGLISH)
ok("an unknown verdict names each measured gap without presenting a zero",
    unreadNote.startsWith("Unknown.") && unreadNote.contains("module list could not be read") &&
    unreadNote.contains("2 module(s) could not be read") &&
    unreadNote.contains("3 unattributed position(s)") && unreadNote.contains("could not be walked"))
AppFootprint noDeclaredGaps = newApp("com.acme.unproven")
noDeclaredGaps.workflowCapability = Fp.CAPABILITY_UNKNOWN
check("an unknown verdict does not invent a reason",
    Fp.capabilityNote(noDeclaredGaps, Locale.ENGLISH).trim(),
    "Unknown. Whether this app contributes to a workflow could not be established.")
check("an attributed app needs no empty-state explanation", Fp.capabilityNote(classOwner, Locale.ENGLISH), "")
ok("dormant cannot be mistaken for a measured zero in the table",
    Fp.extensionPointCell(dormantApp, Locale.ENGLISH).contains(">dormant</span>"))
check("dormant card counts available modules, not configured positions",
    Fp.extensionPointLabel(dormantApp, Locale.ENGLISH),
    " &middot; " + dormantApp.workflowModuleKeys.size() + " available")
check("disabled card counts disabled modules, not configured positions",
    Fp.extensionPointLabel(disabledOnlyApp, Locale.ENGLISH),
    " &middot; " + disabledOnlyApp.workflowModuleKeys.size() + " disabled")
check("unknown card does not label any module as available", Fp.extensionPointLabel(unreadReport, Locale.ENGLISH), "")
AppFootprint workflowCard = new AppFootprint(extensionPointCount: 4, postFunctionCount: 2,
    orderingRiskCount: 1, workflowWalkIncomplete: true)
check("a configured card labels only the post function count",
    Fp.extensionPointLabel(workflowCard, Locale.ENGLISH), " &middot; 2 Post Fn")
String lowerBoundCell = Fp.extensionPointCell(workflowCard, Locale.ENGLISH)
ok("an incomplete walk alone makes the attributed count a lower bound",
    lowerBoundCell.startsWith("4<span") && lowerBoundCell.contains("&#42;"))
check("a known ordering risk is highlighted without an uncertainty marker",
    Fp.orderingCell(workflowCard, Locale.ENGLISH), '<span class="warn">1</span>')
check("the card omits an empty module diagnostics list", Fp.workflowModuleNotesHtml(dormantApp), "")
String unreadModuleNotes = Fp.workflowModuleNotesHtml(measuredApp)
ok("the card shows the unavailable module alongside its reason",
    unreadModuleNotes.contains("com.acme.app:condition-d</span>: Disabled. Implementation class unavailable") &&
    unreadModuleNotes.contains("</ul>"))
t("the card does not call an unknown verdict a number", {
    Fp.extensionPointCell(disabledUnknownApp, Locale.ENGLISH).contains("unknown")
}, true)
t("the metric of a disabled-only app says so", {
    Fp.extensionPointCell(disabledOnlyApp, Locale.ENGLISH).contains("disabled")
}, true)
t("the metric of an app in use stays the count", {
    Fp.extensionPointCell(classOwner, Locale.ENGLISH)
}, "1")
t("the metric marks a count a candidate position could raise", {
    AppFootprint usedAndOpen = newApp("com.acme.used")
    usedAndOpen.extensionPointCount = 2
    usedAndOpen.openWorkflowPositions = 1
    usedAndOpen.workflowCapability = "In use"
    Fp.extensionPointCell(usedAndOpen, Locale.ENGLISH).contains("&#42;")
}, true)

/* New CSV columns go at the end, so every existing column keeps position and unit. */
String legacyCsvTail = 'csv.append("detectedFootprint,diagnostics'
ok("the existing CSV header is still intact up to its last old column",
    endpointText.contains('csv.append("workflowCapability,workflowModules,")') &&
    endpointText.contains(legacyCsvTail))
ok("the existing CSV header is extended at its end",
    endpointText.contains(legacyCsvTail + ',${Fp.WORKFLOW_CSV_COLUMNS}\\n")'))
ok("the existing CSV row is extended at its end",
    (endpointText =~ /csv\.append\(app\.diagnosticCount\)\.append\(","\)\s*csv\.append\(Fp\.workflowCsvCells\(app, openPositionGroups, hiddenApps, extensionPointsOfHiddenApps\)\)\.append\("\\n"\)/).find())
t("the CSV header names the new columns", { Fp.WORKFLOW_CSV_COLUMNS },
    "workflowModulesEnabled,workflowModulesDisabled,workflowModulesUnknown,workflowModuleDiagnostics," +
    "openWorkflowPositions,unattributedExtensionPoints,unattributedExtensionPointReasons," +
    "extensionPointsOfHiddenApps,hiddenWorkflowModuleDiagnostics,orderingUnknown")
t("the CSV cells carry the counts and the diagnostics", {
    Fp.workflowCsvCells(measuredApp, Fp.groupOpenPositions(orphans), [], 5)
}, '3,1,0,"com.acme.app:condition-d DISABLED_MODULE_CLASS_UNAVAILABLE",0,2,"WORKFLOW_CLASS_CATALOG_INCOMPLETE=2",5,"",0')
t("the CSV cells match the header in number", {
    Fp.WORKFLOW_CSV_COLUMNS.split(",").size()
}, 10)

ok("the JSON summary carries the open position count",
    endpointText.contains('unattributedExtensionPoints: unattributedExtensionPoints,'))
ok("the JSON report lists the open positions",
    endpointText.contains('workflowAttribution: Fp.workflowAttributionMap(attributionApps, openPositionGroups, workflowExtensionWalkComplete)'))
t("the JSON attribution block carries both lists", {
    Map block = Fp.workflowAttributionMap([measuredApp], Fp.groupOpenPositions(orphans), true)
    block.unattributedExtensionPoints == 2 && block.complete == true &&
        block.positions.size() == 1 && block.moduleDiagnostics.size() == 1 &&
        block.moduleDiagnostics[0].app == "com.acme.app"
}, true)
t("its rows hold plain lists for the JSON writer", {
    Fp.workflowAttributionMap([measuredApp], Fp.groupOpenPositions(orphans), true)
        .positions[0].kinds instanceof List
}, true)
t("a row an app could be behind sorts before one it cannot", {
    WorkflowExtension plain = new WorkflowExtension(kind: Fp.KIND_POST_FUNCTION,
        className: "a.Native", openReason: "OWNER_NOT_PROVEN")
    WorkflowExtension possible = new WorkflowExtension(kind: Fp.KIND_POST_FUNCTION,
        className: "z.Unread", openReason: "WORKFLOW_CLASS_CATALOG_INCOMPLETE",
        openCandidates: ["com.acme.rival"])
    Fp.groupOpenPositions([plain, possible]).collect { it.evidence }
}, ["z.Unread", "a.Native"])
t("an incomplete walk marks the CSV total as a lower bound", {
    Fp.workflowCsvCells(walkFailureApp, [], [], 0).contains('"WORKFLOW_WALK_INCOMPLETE"')
}, true)
ok("the report renders the attribution section",
    endpointText.contains('Fp.workflowAttributionHtml(attributionApps, openPositionGroups, workflowExtensionWalkComplete, numberLocale)'))
ok("the instance summary counts the unknown verdicts apart",
    endpointText.contains('workflowCapabilityUnknownApps: totalUnknownWorkflowApps') &&
    endpointText.contains('workflowCapabilityDisabledOnlyApps: totalDisabledOnlyWorkflowApps'))

/* -- report preserves the quality of unresolved evidence -------------------- */
({ ->
        AppFootprint evidenceApp = new AppFootprint(pluginKey: "com.acme.inventory", displayName: "Inventory")
        evidenceApp.recordWorkflowModule(new WorkflowModuleRead(completeKey: "com.acme.inventory:missing", failure: "ignored"))
        evidenceApp.recordWorkflowModule(new WorkflowModuleRead(moduleKey: "", completeKey: "com.acme.inventory:", failure: "ignored"))
        evidenceApp.recordWorkflowModule(new WorkflowModuleRead(moduleKey: "condition", completeKey: "com.acme.inventory:condition", enabled: false))
        evidenceApp.recordWorkflowModule(new WorkflowModuleRead(moduleKey: "condition", completeKey: "com.acme.inventory:condition",
            enabled: true, failure: "duplicate descriptor must not override the first read"))
        check.call("unnamed and duplicate module reads never inflate the diagnostics table",
            evidenceApp.workflowModuleDiagnostics().collect { Map<String, Object> note -> note.get("code") },
            [Fp.DISABLED_MODULE_CLASS_UNAVAILABLE])
        check.call("a disabled module is not a diagnostic read error", evidenceApp.diagnostics, [])
        String disabledOnly = Fp.workflowAttributionHtml([evidenceApp], [], true, Locale.ENGLISH)
        ok.call("disabled-only evidence is an informational report, not a warning",
            disabledOnly.contains('class="diag diag-info"') && disabledOnly.contains("DISABLED_MODULE_CLASS_UNAVAILABLE"))
        evidenceApp.recordWorkflowModule(new WorkflowModuleRead(moduleKey: "unknown", completeKey: "com.acme.inventory:unknown",
            failure: "class lookup failed"))
        String unread = Fp.workflowAttributionHtml([evidenceApp], [], true, Locale.ENGLISH)
        ok.call("failed reads upgrade the visible report to a warning and preserve the failure reason",
            unread.contains('class="diag diag-warn"') && unread.contains("class lookup failed"))

        List<WorkflowExtension> unowned = [
            new WorkflowExtension(openReason: "OWNER_NOT_PROVEN"),
            new WorkflowExtension(className: "a.Native", kind: Fp.KIND_CONDITION, openReason: "OWNER_NOT_PROVEN"),
            new WorkflowExtension(fullModuleKey: "com.acme.disabled:condition", openReason: "OWNER_NOT_PROVEN",
                openDisabledCandidates: ["com.acme.disabled"])
        ]
        for (int slot = 1; slot <= 7; slot++) {
            unowned.add(new WorkflowExtension(className: "z.Unknown", kind: Fp.KIND_POST_FUNCTION,
                workflowName: "Approval", transitionName: "Submit", position: slot,
                openReason: "WORKFLOW_CLASS_CATALOG_INCOMPLETE", openCandidates: ["com.acme.rival"]))
        }
        List<Map<String, Object>> groups = Fp.groupOpenPositions(unowned)
        check.call("possible owners come first, disabled possible owners next, then no candidate",
            groups.collect { Map<String, Object> group -> group.get("evidence") },
            ["z.Unknown", "com.acme.disabled:condition", "a.Native", "no class or type"])
        check.call("an unknown extension kind is omitted rather than invented", groups.get(3).get("kinds"), [])
        check.call("the summary still counts all positions when examples have a display limit", Fp.openPositionTotal(groups), 10)
        String visible = Fp.workflowAttributionHtml([], groups, true, Locale.ENGLISH)
        ok.call("the HTML marks its abbreviated examples but does not imply that the total is incomplete",
            visible.contains("10 workflow position(s) without an owner") && visible.contains("; ...") &&
            !visible.contains("lower bound"))

        Map<String, String> classIndex = [:]
        List<WorkflowModuleRead> censusReads = []
        List<String> censusGaps = []
        List<String> censusNotes = []
        AppFootprint unnamed = Fp.readHiddenPlugin(new FakeCensusPlugin(key: "com.acme.unlabelled", name: "", descriptors: [
            new FakeCensusWebModule(key: "java", completeKey: "com.acme.unlabelled:java", moduleClass: String),
            new FakeCensusWebModule(key: "groovy", completeKey: "com.acme.unlabelled:groovy", moduleClass: groovy.lang.Closure),
            new FakeCensusWebModule(key: "app", completeKey: "com.acme.unlabelled:app", moduleClass: Op1602ConditionC)
        ]), new FakeStates(), classIndex, censusReads, censusGaps, censusNotes)
        check.call("hidden plugins without a readable name retain their stable key in the report",
            unnamed.displayName, "com.acme.unlabelled")
        check.call("Java and Groovy framework classes are not claimed as app-specific owner evidence",
            classIndex, [(Op1602ConditionC.getName()): "com.acme.unlabelled"])
}).call()

/* -- the owner index covers every plugin, the report filters only list apps ----- */

/*
 * Measured on Jira 11.3.12: with includeSystem=false, 274 positions read as having no
 * proven owner, with includeSystem=true none did. Their owner exists. The filter had
 * only kept it out of the class index.
 */
def op1602Census = {

def censusRead = { FakeCensusPlugin plugin, FakeStates states, List reads, Map owners, Set unread, List censusSink ->
    return soft("census " + plugin.key) {
        Fp.readHiddenPlugin(plugin, states, owners, reads, unread, censusSink)
    }
}
def module = { String plugin, String key, Class impl, Throwable failure = null, Class moduleClass = null ->
    new FakeCensusModule(key: key, completeKey: plugin + ":" + key, impl: impl, failure: failure,
        moduleClass: moduleClass)
}

List ownerReads = []
Map ownerClasses = [:]
Set ownerUnread = new HashSet()
List<String> ownerSink = []
AppFootprint visibleApp = newApp("com.acme.visible")
register(visibleApp, ownerReads, "condition", Boolean.TRUE, Op1602ConditionA)
FakeStates systemStates = new FakeStates(states: ["com.atlassian.system:permission": Boolean.TRUE])
FakeCensusModule systemWorkflowModule = module("com.atlassian.system", "permission", Op1602ConditionB)
FakeCensusWebModule systemWebModule = new FakeCensusWebModule(key: "web",
    completeKey: "com.atlassian.system:web", moduleClass: Op1602ConditionC)
Object systemHolder = censusRead(new FakeCensusPlugin(key: "com.atlassian.system", name: "System",
    descriptors: [systemWorkflowModule, systemWebModule]), systemStates, ownerReads, ownerClasses,
    ownerUnread, ownerSink)
WorkflowExtension ownerHidden = classOnly(Op1602ConditionB)
WorkflowExtension ownerHiddenByModuleClass = classOnly(Op1602ConditionC)
WorkflowExtension ownerVisible = classOnly(Op1602ConditionA)
WorkflowExtension ownerNowhere = new WorkflowExtension(kind: Fp.KIND_CONDITION, className: "com.acme.nowhere.Thing")
List<WorkflowExtension> ownerPositions = [ownerHidden, ownerHiddenByModuleClass, ownerVisible, ownerNowhere]
scan([visibleApp], ownerReads, ownerPositions, ownerClasses, ownerUnread)

t("a filter hides the owner: the position still has one",
    { ownerHidden.ownerPluginKey }, "com.atlassian.system")
t("it is not open", { ownerHidden.openReason }, null)
t("the weaker module class index covers hidden plugins too",
    { ownerHiddenByModuleClass.ownerPluginKey }, "com.atlassian.system")
t("the visible app keeps its own position only", { visibleApp.extensionPointCount }, 1)
t("and its verdict stays settled", { visibleApp.workflowCapability }, "In use")
t("a position of a hidden app is counted as such",
    { Fp.hiddenOwnerPositions(ownerPositions, [visibleApp]) }, 2)
t("a key match to a hidden app counts as well", {
    Fp.hiddenOwnerPositions([new WorkflowExtension(ownerPluginKey: "com.atlassian.system",
        attribution: Fp.BY_MODULE_KEY)], [visibleApp])
}, 1)
t("a class in no plugin stays unattributed", { ownerNowhere.openReason }, "OWNER_NOT_PROVEN")
t("and it is the only one that does",
    { Fp.openPositionTotal(Fp.groupOpenPositions(ownerPositions)) }, 1)
t("every position lands in exactly one bucket", {
    visibleApp.extensionPointCount + Fp.hiddenOwnerPositions(ownerPositions, [visibleApp]) +
        Fp.openPositionTotal(Fp.groupOpenPositions(ownerPositions))
}, ownerPositions.size())
t("listing the owner moves the position over, nothing else", {
    Fp.hiddenOwnerPositions(ownerPositions, [visibleApp, new AppFootprint(pluginKey: "com.atlassian.system")])
}, 0)
t("a clean hidden plugin adds no diagnostic", { ownerSink }, [])
t("the holder says it is not listed", { systemHolder.hiddenByFilter }, true)
t("the census reads enablement only where the class needs it",
    { systemStates.reads }, ["com.atlassian.system:permission"])
t("and the workflow class exactly once", { systemWorkflowModule.reads }, 1)
t("a hidden module is named when it is the only candidate for naming", {
    WorkflowExtension named = classOnly(Op1602ConditionB)
    named.identity.add("com.acme.canned.HiddenThing")
    List hiddenNamedReads = []
    soft("named") {
        Fp.readHiddenPlugin(new FakeCensusPlugin(key: "com.acme.hidden", name: "Hidden", descriptors: [
            module("com.acme.hidden", "prefix-com.acme.canned.HiddenThing", Op1602ConditionB)]),
            new FakeStates(states: ["com.acme.hidden:prefix-com.acme.canned.HiddenThing": Boolean.TRUE]),
            [:], hiddenNamedReads, new HashSet(), [])
    }
    Fp.attributeExtensions([named], [], [:], hiddenNamedReads, new HashSet())
    named.moduleKey
}, "prefix-com.acme.canned.HiddenThing")

/* The first index entry stays with a listed app, because it is read first. */
t("a module class of a listed app keeps the fallback entry", {
    Map fallback = [(Op1602ConditionC.getName()): "com.acme.visible"]
    Fp.readHiddenPlugin(new FakeCensusPlugin(key: "com.atlassian.system", name: "System",
        descriptors: [systemWebModule]), systemStates, fallback, [], new HashSet(), [])
    fallback[Op1602ConditionC.getName()]
}, "com.acme.visible")

/* -- hidden apps compete under the same rules, and their gaps stay visible ------- */

List disabledHiddenReads = []
List<String> disabledHiddenSink = []
AppFootprint disabledHiddenOwner = newApp("com.acme.owner")
register(disabledHiddenOwner, disabledHiddenReads, "condition", Boolean.TRUE, Op1602ConditionA)
Object disabledHidden = censusRead(new FakeCensusPlugin(key: "com.acme.hidden", name: "Hidden",
    descriptors: [module("com.acme.hidden", "condition", null)]),
    new FakeStates(states: ["com.acme.hidden:condition": Boolean.FALSE]),
    disabledHiddenReads, [:], new HashSet(), disabledHiddenSink)
WorkflowExtension disabledHiddenPosition = classOnly(Op1602ConditionA)
scan([disabledHiddenOwner], disabledHiddenReads, [disabledHiddenPosition])
t("a hidden disabled module does not compete",
    { disabledHiddenPosition.ownerPluginKey }, "com.acme.owner")
t("and raises no read error", { disabledHiddenSink }, [])
t("its note stays visible, marked as not listed", {
    Fp.workflowAttributionMap([disabledHiddenOwner, disabledHidden], [], true).moduleDiagnostics.collect {
        it.module + " " + it.code + " " + it.hidden }
}, ["com.acme.hidden:condition DISABLED_MODULE_CLASS_UNAVAILABLE true"])
t("the section says so", {
    Fp.workflowAttributionHtml([disabledHiddenOwner, disabledHidden], [], true, Locale.ENGLISH)
        .contains("not listed by the current filters")
}, true)

List enabledHiddenReads = []
List<String> enabledHiddenSink = []
AppFootprint enabledHiddenOwner = newApp("com.acme.owner")
register(enabledHiddenOwner, enabledHiddenReads, "condition", Boolean.TRUE, Op1602ConditionA)
Object enabledHidden = censusRead(new FakeCensusPlugin(key: "com.acme.hidden", name: "Hidden",
    descriptors: [module("com.acme.hidden", "condition", null)]),
    new FakeStates(states: ["com.acme.hidden:condition": Boolean.TRUE]),
    enabledHiddenReads, [:], new HashSet(), enabledHiddenSink)
WorkflowExtension enabledHiddenPosition = classOnly(Op1602ConditionA)
scan([enabledHiddenOwner], enabledHiddenReads, [enabledHiddenPosition])
t("a hidden enabled module without a class competes",
    { enabledHiddenPosition.openCandidates }, ["com.acme.hidden", "com.acme.owner"])
t("and leaves the listed app's verdict open",
    { enabledHiddenOwner.workflowCapability }, "Unknown")
t("its gap reaches the report-wide diagnostics", {
    enabledHiddenSink.size() == 1 && enabledHiddenSink[0].contains("ENABLED_MODULE_CLASS_UNAVAILABLE") &&
        enabledHiddenSink[0].contains("com.acme.hidden:condition")
}, true)

List throwingHiddenReads = []
List<String> throwingHiddenSink = []
AppFootprint throwingHiddenOwner = newApp("com.acme.owner")
register(throwingHiddenOwner, throwingHiddenReads, "condition", Boolean.TRUE, Op1602ConditionA)
censusRead(new FakeCensusPlugin(key: "com.acme.hidden", name: "Hidden", descriptors: [
    module("com.acme.hidden", "condition", null, new IllegalStateException("broken lookup"))]),
    new FakeStates(states: ["com.acme.hidden:condition": Boolean.FALSE]),
    throwingHiddenReads, [:], new HashSet(), throwingHiddenSink)
WorkflowExtension throwingHiddenPosition = classOnly(Op1602ConditionA)
scan([throwingHiddenOwner], throwingHiddenReads, [throwingHiddenPosition])
t("a failed read in a hidden app competes, also when disabled",
    { throwingHiddenPosition.ownerPluginKey }, null)
t("and it is a reported read error", {
    throwingHiddenSink.size() == 1 && throwingHiddenSink[0].contains("MODULE_IMPLEMENTATION_READ_FAILED")
}, true)

FakeStates brokenStates = new FakeStates(states: ["com.acme.hidden:condition": new IllegalArgumentException("gone")])
List<String> brokenStateSink = []
List brokenStateReads = []
censusRead(new FakeCensusPlugin(key: "com.acme.hidden", name: "Hidden", descriptors: [
    module("com.acme.hidden", "condition", Op1602ConditionB)]), brokenStates, brokenStateReads, [:],
    new HashSet(), brokenStateSink)
t("an unreadable enablement in a hidden app is noted",
    { brokenStateSink.size() == 1 && brokenStateSink[0].contains("com.acme.hidden:condition") }, true)
t("and its class still proves the owner", { brokenStateReads[0].className }, Op1602ConditionB.getName())

List listHiddenReads = []
Set listHiddenUnread = new HashSet()
List<String> listHiddenSink = []
AppFootprint listHiddenOwner = newApp("com.acme.owner")
register(listHiddenOwner, listHiddenReads, "condition", Boolean.TRUE, Op1602ConditionA)
censusRead(new FakeCensusPlugin(key: "com.acme.hidden", name: "Hidden",
    failure: new IllegalStateException("no list")), new FakeStates(), listHiddenReads, [:],
    listHiddenUnread, listHiddenSink)
WorkflowExtension listHiddenPosition = classOnly(Op1602ConditionA)
scan([listHiddenOwner], listHiddenReads, [listHiddenPosition], [:], listHiddenUnread)
t("an unreadable module list of a hidden app competes",
    { listHiddenPosition.openCandidates }, ["com.acme.hidden", "com.acme.owner"])
t("and is reported", { listHiddenSink.size() == 1 && listHiddenSink[0].contains("com.acme.hidden") }, true)

/* The census reads plugins this report never touched before, so it must not be able to end it. */
List<String> brokenDescriptorSink = []
Set brokenDescriptorUnread = new HashSet()
List brokenDescriptorReads = []
censusRead(new FakeCensusPlugin(key: "com.acme.broken", name: "Broken", descriptors: [
    new FakeCensusWebModule(keyFailure: new NoClassDefFoundError("gone"))]),
    new FakeStates(), brokenDescriptorReads, [:], brokenDescriptorUnread, brokenDescriptorSink)
t("a descriptor that cannot even name itself leaves the list unread", {
    brokenDescriptorUnread.contains("com.acme.broken") && brokenDescriptorSink.size() == 1
}, true)

t("a failed module class read is a diagnostic, not a null", {
    List<String> failSink = []
    Object value = Fp.readModuleClass(new FakeCensusWebModule(moduleClassFailure:
        new IllegalStateException("boom")), "p:m", failSink)
    value == null && failSink.size() == 1 && failSink[0].startsWith("module class p:m") && failSink[0].contains("boom")
}, true)
t("a read module class is returned by name", {
    Fp.readModuleClass(new FakeCensusWebModule(moduleClass: Op1602ConditionC), "p:m", [])
}, Op1602ConditionC.getName())

ok("the endpoint reads hidden plugins inside the plugin key catalog",
    (endpointText =~ /for \(Plugin plugin : pluginAccessor\.getPlugins\(\)\) \{[\s\S]{0,500}Fp\.readHiddenPlugin\(plugin, pluginAccessor, moduleClassOwners,\s*allWorkflowModuleReads, unreadModuleLists, globalDiagnostics\)/).find())
ok("the endpoint reads the module class through the shared helper",
    endpointText.contains('Fp.readModuleClass(descriptor, module.completeKey, app.diagnostics)'))
ok("the summary carries the positions of hidden apps",
    endpointText.contains('extensionPointsOfHiddenApps: extensionPointsOfHiddenApps,'))
ok("the HTML names them",
    endpointText.contains('Extension Points of Hidden Apps'))
ok("the census time is measured",
    endpointText.contains('pluginCensusMs: pluginCensusMs'))
ok("hidden gaps reach the report-wide block",
    endpointText.contains('Fp.workflowAttributionHtml(attributionApps, openPositionGroups, workflowExtensionWalkComplete, numberLocale)') &&
    endpointText.contains('workflowAttribution: Fp.workflowAttributionMap(attributionApps, openPositionGroups, workflowExtensionWalkComplete)'))

/* -- ordering: an unknown owner behind a post function proves nothing ------------- */

def chainOf = { List<String> owners ->
    int position = 0
    owners.collect { String owner -> new WorkflowExtension(kind: Fp.KIND_POST_FUNCTION, workflowName: "WF",
        scope: "Transition", transitionId: 1, chain: "post", position: ++position,
        chainLength: owners.size(), ownerPluginKey: owner) }
}
def statusOf = { WorkflowExtension extension -> extension.orderingStatus }

List<WorkflowExtension> unknownBehind = chainOf(["com.acme.app", null])
Fp.markOrdering(unknownBehind)
t("an unknown owner behind a post function is not a proven foreign owner",
    { unknownBehind[0].followedByOther }, 0)
t("it stays counted as running behind", { unknownBehind[0].followedBy }, 1)
t("and is counted as unknown", { unknownBehind[0].followedByUnknown }, 1)
t("so it claims no ordering dependency", { unknownBehind[0].orderingRisk }, false)
t("and the status says it is open", { statusOf(unknownBehind[0]) }, "UNKNOWN")

List<WorkflowExtension> foreignAndUnknown = chainOf(["com.acme.app", null, "com.acme.other"])
Fp.markOrdering(foreignAndUnknown)
t("a proven foreign owner settles it, whatever else is unknown",
    { foreignAndUnknown[0].orderingRisk }, true)
t("with only the proven one counted as foreign", { foreignAndUnknown[0].followedByOther }, 1)
t("and the unknown one apart", { foreignAndUnknown[0].followedByUnknown }, 1)
t("the status is yes", { statusOf(foreignAndUnknown[0]) }, "YES")

List<WorkflowExtension> sameOwner = chainOf(["com.acme.app", "com.acme.app"])
Fp.markOrdering(sameOwner)
t("the app's own function behind it is no dependency", { statusOf(sameOwner[0]) }, "NO")
List<WorkflowExtension> ownUnknown = chainOf([null, "com.acme.app"])
Fp.markOrdering(ownUnknown)
t("an unknown owner has no proven foreign follower either", { ownUnknown[0].followedByOther }, 0)
WorkflowExtension conditionEntry = new WorkflowExtension(kind: Fp.KIND_CONDITION, workflowName: "WF", chain: "c")
Fp.markOrdering([conditionEntry])
t("the question does not arise for a condition", { statusOf(conditionEntry) }, "NOT_APPLICABLE")

({ ->
    List<WorkflowExtension> noExtensions = Fp.walkWorkflow(null,
        new FakeWorkflowDescriptor(steps: [new FakeStep(identifier: 1, label: "Open")]), new ArrayList<String>())
    Fp.markOrdering(noExtensions)
    Fp.markOrdering(null)
    check.call("walking and ordering a workflow without extensions does not create a synthetic position",
        noExtensions, [])
}).call()

ok("red before green: the old rule claims a dependency from an unknown owner", {
    List<WorkflowExtension> chain = chainOf(["com.acme.app", null])
    String otherOwner = chain[1].ownerPluginKey
    otherOwner == null || otherOwner != chain[0].ownerPluginKey
}.call())

List orderingReads = []
AppFootprint orderingApp = newApp("com.acme.app")
register(orderingApp, orderingReads, "function", Boolean.TRUE, Op1602ConditionA)
orderingApp.workflowExtensions.addAll(unknownBehind.subList(0, 1))
orderingApp.finish()
t("the app counts the open question", { orderingApp.orderingUnknownCount }, 1)
t("not as a dependency", { orderingApp.orderingRiskCount }, 0)
t("the JSON carries it", { orderingApp.asMap(false).footprint.orderingUnknown }, 1)
t("position by position too",
    { orderingApp.asMap(false).footprint.workflowExtensions[0].followedByUnknown }, 1)
t("and with its status",
    { orderingApp.asMap(false).footprint.workflowExtensions[0].orderingStatus }, "UNKNOWN")
/* Another app view uses the classified post-function alongside other extension kinds. */
AppFootprint mixedWorkflowApp = newApp("com.acme.app")
mixedWorkflowApp.workflowExtensions.addAll([
    foreignAndUnknown[0],
    new WorkflowExtension(kind: Fp.KIND_VALIDATOR, workflowName: "WF", scope: "Transition", transitionId: 1),
    new WorkflowExtension(kind: Fp.KIND_PRE_FUNCTION, workflowName: "WF", scope: "Transition", transitionId: 1),
    new WorkflowExtension(kind: Fp.KIND_CONDITION, workflowName: "WF", scope: "Global", transitionId: 2)
])
mixedWorkflowApp.finish()
Map<String, Object> mixedWorkflowReport = (Map<String, Object>) mixedWorkflowApp.asMap(false).get("footprint")
check("workflow summary counts the validator as its own kind", mixedWorkflowReport.get("validators"), 1)
check("workflow summary counts the pre-function separately", mixedWorkflowReport.get("preFunctions"), 1)
check("workflow summary records a proven foreign follower as an ordering risk",
    mixedWorkflowReport.get("orderingRisks"), 1)
check("workflow summary counts one workflow for several extension points",
    mixedWorkflowReport.get("extensionWorkflows"), 1)
check("workflow summary counts distinct transitions, not individual extension points",
    mixedWorkflowReport.get("extensionTransitions"), 2)
mixedWorkflowApp.workflowExtensions.add(new WorkflowExtension(kind: Fp.KIND_VALIDATOR,
    workflowName: "WF", scope: "Transition", transitionId: 3))
mixedWorkflowApp.finish()
check("distinct transition IDs in the same scope remain distinct in the report",
    ((Map<String, Object>) mixedWorkflowApp.asMap(false).get("footprint")).get("extensionTransitions"), 3)

ok("the summary carries the open ordering count",
    endpointText.contains('orderingUnknown: totalOrderingUnknown,'))
ok("the card marks a zero that an unknown follower could change",
    endpointText.contains('Fp.orderingCell(app, numberLocale)'))
t("that mark is a lower bound on the count", {
    Fp.orderingCell(orderingApp, Locale.ENGLISH).contains("&#42;") &&
        Fp.orderingCell(orderingApp, Locale.ENGLISH).startsWith("0")
}, true)

}
op1602Census.call()

ok("no fixture step failed: " + op1602SetupFailures, op1602SetupFailures.isEmpty())

}
op1602Section.call()

check("Jira payload copy accepts a null map", PageExport.copyMap(null), [:])
check("Jira payload copy preserves non-null names and values", PageExport.copyMap([one: 1, two: 2]), [one: 1, two: 2])
check("export number fallback also handles values just outside the long range",
    PageExport.lng([duration: '9223372036854775808'], 'duration'), 0L)
check("absent search text stays empty rather than becoming a query literal", PageExport.cqlTerm(null), '')
List<Map<String, Object>> categoryRowsWithMissingNames = new ArrayList<Map<String, Object>>()
categoryRowsWithMissingNames.add([counts: [(null): 2, ' ': 3, 'UI': 1]])
categoryRowsWithMissingNames.add([counts: [UI: 4]])
check("an absent or blank category name does not become a dimension in the page",
    PageExport.foldCounts(categoryRowsWithMissingNames, 'counts'), [UI: 5])

Closure exerciseExportProjection = {
    PageExportInput inputs = PageExport.exportInput([spaceKey: ' OPS ', title: ' Report ', parentPageId: 42,
        parentTitle: ' ', options: [numbers: ' EN ']])
    check('request parsing keeps IDs as text, trims fields and honours locale',
        [inputs.spaceKey, inputs.title, inputs.parentId, inputs.parentTitle, inputs.numberLocale],
        ['OPS', 'Report', '42', '', Locale.ENGLISH])
    PageExportInput emptyInputs = PageExport.exportInput([:])
    check('missing request fields retain the legacy defaults',
        [emptyInputs.spaceKey, emptyInputs.title, emptyInputs.parentId, emptyInputs.parentTitle, emptyInputs.numberLocale],
        ['', '', '', '', Locale.GERMANY])

    List<Map<String, Object>> pageHits = new ArrayList<Map<String, Object>>()
    pageHits.add([id: '42', title: 'Report'])
    Map<String, Object> hitPayload = PageExport.pageSearchPayload('OPS', [pages: pageHits, truncated: true])
    check('page search preserves the ordered browser response', new ArrayList(hitPayload.entrySet()),
        new ArrayList([ok: true, action: 'pages', spaceKey: 'OPS', pages: pageHits, truncated: true].entrySet()))
    check('explicit English export numbers are case insensitive', PageExport.exportNumberLocale([numbers: ' EN ']), Locale.ENGLISH)
    check('unknown export number locale keeps the German default', PageExport.exportNumberLocale([numbers: 'fr']), Locale.GERMANY)

    Map<String, Object> selected = [apps: [[pluginKey: 'vendor.app']]]
    check('missing report title is refused first', PageExport.exportProblem('', '31', 'Parent', [:]),
        'No page title was given.')
    check('conflicting parent instructions are refused before payload validation',
        PageExport.exportProblem('Report', '31', 'Parent', [:]), PageExport.PARENT_BOTH)
    check('oversized title is refused before missing apps', PageExport.exportProblem('X' * 256, '', '', [:]),
        'The page title exceeds 255 characters.')
    check('payload without apps is refused', PageExport.exportProblem('Report', '', '', [:]),
        'The export payload carries no apps. Nothing is written.')
    check('valid request passes common validation', PageExport.exportProblem('Report', '', 'Parent', selected), '')

    DecisionRead failedRead = new DecisionRead().fail('existing page is unreadable')
    long started = System.currentTimeMillis()
    Map<String, Object> refusal = PageExport.readRefusal(failedRead, 'OPS', 'Report', started)
    Object time = refusal.remove('executionMs')
    check('decision refusal preserves field order and the no-write result', new ArrayList(refusal.entrySet()),
        new ArrayList([ok: false, written: false, stage: 'read', error: failedRead.reason,
            decisionRead: failedRead.outcome, decisionReadDetail: failedRead.asMap(), spaceKey: 'OPS', title: 'Report'].entrySet()))
    ok('decision refusal includes a duration', time instanceof Long)

    DecisionRead parsedRead = new DecisionRead(outcome: DecisionRead.PARSED)
    ExportOutcome written = new ExportOutcome(decisionsRead: 2, decisionsCarried: 1)
    written.orphanKeys.add('vendor.old')
    Map<String, Object> writtenResponse = [ok: true]
    PageExport.appendDecisionResult(writtenResponse, 'move', [applied: 'false', reason: 'not at requested parent'],
        parsedRead, written, started)
    time = writtenResponse.remove('executionMs')
    check('write response preserves provenance, orphan order and result types', new ArrayList(writtenResponse.entrySet()),
        new ArrayList([ok: true, parentMove: 'move', parentApplied: 'false', parentAppliedReason: 'not at requested parent',
            decisionRead: 'parsed', decisionReadDetail: parsedRead.asMap(), decisionsRead: 2, decisionsCarried: 1,
            orphanedDecisions: 1, orphanedKeys: ['vendor.old'], warnings: []].entrySet()))
    ok('decision success includes a duration', time instanceof Long)
    check('app identity is ordered and keeps unknown system provenance',
        new ArrayList(PageExport.appIdentity('vendor.app', 'Display', 'Vendor', '2', false, null).entrySet()),
        new ArrayList([pluginKey: 'vendor.app', displayName: 'Display', vendor: 'Vendor', version: '2', enabled: false,
            systemProvided: null].entrySet()))
}
exerciseExportProjection.call()

// A plugin can unload between descriptor inventory and evidence reads. Keep the
// two failures independent, and prove that they do not make the plugin disappear.
def exerciseHiddenPluginReadFailures = {
    String key = 'vendor.hidden'
    String brokenClass = key + ':unloaded-class'
    String brokenState = key + ':unreadable-state'
    FakeCensusPlugin plugin = new FakeCensusPlugin(key: key, name: 'Hidden', descriptors: [
        new FakeCensusWebModule(key: 'unloaded-class', completeKey: brokenClass,
            moduleClassFailure: new NoClassDefFoundError('vendor.HiddenModule')),
        new FakeCensusModule(key: 'unreadable-state', completeKey: brokenState,
            moduleClass: Op1602ConditionC, impl: Op1602ConditionC)
    ])
    FakeStates states = new FakeStates(states: [(brokenState): new IllegalStateException('plugin stopping')])
    Map<String, String> faultOwners = new LinkedHashMap<String, String>()
    List<WorkflowModuleRead> reads = new ArrayList<WorkflowModuleRead>()
    Set<String> unreadLists = new TreeSet<String>()
    List<String> notes = new ArrayList<String>()
    Fp.readHiddenPlugin(plugin, states, faultOwners, reads, unreadLists, notes)
    check('class failure does not claim ownership or discard the following descriptor',
        faultOwners, [(Op1602ConditionC.name): key])
    check('only the workflow module requires enablement', states.reads, [brokenState])
    check('failed enablement leaves class evidence and an unknown flag',
        reads.collect { WorkflowModuleRead read -> [read.className, read.enabled] }, [[Op1602ConditionC.name, null]])
    check('two module faults do not make the descriptor list unreadable', unreadLists, [] as Set)
    ok('report distinguishes class and enablement failures', notes.size() == 2 &&
        notes[0].contains('module class ' + brokenClass + ' -> NoClassDefFoundError') &&
        notes[1].contains('module enabled flag ' + brokenState + ' -> IllegalStateException'))
}
exerciseHiddenPluginReadFailures.call()

// A measured partition and the issue counters are different evidence sources.
// An active count can be incomplete while the measured workflow partition is complete.
def exerciseIndependentImpactEvidence = {
    WorkflowReference missingCount = new WorkflowReference(name: 'Deploy', reachState: Fp.MEASURED,
        reachPartitionState: Fp.MEASURED)
    missingCount.projectKeys.add('ACTIVE')
    missingCount.activeProjectKeys.add('ACTIVE')
    AppFootprint missingCountApp = new AppFootprint()
    missingCountApp.workflowReferences.add(missingCount)
    missingCountApp.finish(Collections.<String, Long>emptyMap(), Collections.<String, Long>emptyMap())
    ok('missing active count does not make the workflow partition incomplete',
        missingCountApp.activeImpactPartial && !missingCountApp.archivedImpactPartial &&
            !missingCountApp.workflowReachPartitionPartial)
    check('missing count remains a partial assessment',
        ImpactAnalyzer.assessJira(missingCountApp, true, true, true, 10L, 10L, 10L, 10L, false).partial, true)

    WorkflowReference failedReach = new WorkflowReference(name: 'Unreadable', reachState: Fp.ERROR)
    AppFootprint unreadable = new AppFootprint()
    unreadable.workflowReferences.add(failedReach)
    unreadable.finish()
    ok('a failed workflow lookup independently marks its reach and partition partial',
        unreadable.activeImpactPartial && unreadable.archivedImpactPartial && unreadable.workflowReachPartitionPartial)
}
exerciseIndependentImpactEvidence.call()

def exerciseOptionalWorkflowEvidence = {
    check('no search needle is never token-safe', Fp.tokenSafe(null), false)
    check('an unavailable token index has no blob', Fp.blob(null), '')
    check('missing and unrelated ownership keys cannot yield a module key',
        [Fp.moduleKeyOf(null, 'app'), Fp.moduleKeyOf('appmodule', null),
            Fp.moduleKeyOf('othermodule', 'app')], [null, null, null])

    WorkflowExtension named = new WorkflowExtension(moduleKey: 'explicit')
    named.identity.add('com.example.workflow.Decision')
    Fp.identifyModule(named, ['derived-com.example.workflow.Decision'])
    check('explicit ownership evidence beats the descriptor hint', named.moduleKey, 'explicit')

    WorkflowExtension classOnly = new WorkflowExtension(className: 'vendor.Unlisted')
    Fp.attributeExtensions([classOnly], Collections.<String>emptyList(), null,
        Collections.<WorkflowModuleRead>emptyList(), ['vendor.unreadable'])
    check('an absent secondary index does not turn an unreadable catalogue into an owner',
        [classOnly.ownerPluginKey, classOnly.openReason, classOnly.openCandidates],
        [null, Fp.OPEN_CLASS_CATALOG_INCOMPLETE, ['vendor.unreadable']])
}
exerciseOptionalWorkflowEvidence.call()

/* ---- result --------------------------------------------------------------- */

println "PASSED: " + passed
println "FAILED: " + failed
failures.each { println "  FAIL " + it }
if (failed > 0) {
    System.exit(1)
}
println "ALL TESTS PASSED"
