/* Common export policy and storage helpers; product lookups and writes stay local. */
abstract class PageExportPolicy {
    /* A request carries either the id of a picked parent or the title of one to
     * be created, never both. The refusal text is a constant so the offline
     * suite can assert on the contract rather than on a copy of the sentence. */
    static final String PARENT_BOTH = "The request carries a parent page id and a parent page title at the same time. " +
        "Exactly one of them is expected: the id of a page that was picked, or the title of a page to create. " +
        "Nothing is written."

    /* The parent instruction of a request: exactly one of id and title, or
     * neither. Empty on success, otherwise the reason. Pure string logic on
     * purpose, so the rule that a request never carries both is checked by the
     * offline suite and not only on a running instance. */
    static String parentProblem(String parentId, String parentTitle, String reportTitle) {
        String id = parentId == null ? "" : parentId.trim()
        String parent = parentTitle == null ? "" : parentTitle.trim()
        String report = reportTitle == null ? "" : reportTitle.trim()
        if (!id.isEmpty() && !parent.isEmpty()) {
            return PARENT_BOTH
        }
        if (parent.length() > MAX_TITLE_CHARS) {
            return "The parent page title exceeds " + String.valueOf(MAX_TITLE_CHARS) + " characters."
        }
        /* A page cannot be its own parent, and Confluence titles are unique per
         * space, so the two titles being equal has no outcome that works. Caught
         * here rather than halfway through: otherwise the container page is
         * created first and the report write then fails on the duplicate title,
         * leaving a page behind that nothing was ever filed under. */
        if (!parent.isEmpty() && parent.equalsIgnoreCase(report)) {
            return "The parent page and the report page carry the same title \"" + parent +
                "\". A page cannot be its own parent. Nothing is written."
        }
        return ""
    }

    /* ---- Parent position */

    /* What this run does about the position of the report page.
     *
     * A parent named in THIS run - picked from the search or created from a typed
     * title - is an instruction, and it is carried out even when the report page
     * already exists. That is the defect this replaces: the parent was applied on
     * the create branch only, so a second run rewrote the report and left it
     * wherever it was, while the response still reported the parent.
     *
     * The protection the old guard was built for is kept, narrowed to the case it
     * actually covers: a run that names no parent does not touch the position, so
     * a page an administrator moved by hand stays moved. */
    static final String MOVE_REQUESTED = "move"
    static final String MOVE_NOT_REQUESTED = "not-requested"
    static final String MOVE_ALREADY_THERE = "already-there"

    /* Pure decision, no instance needed, so the offline suite checks the rule and
     * not a run that happened to behave. An unknown current position resolves to
     * "move": carrying out the instruction is the safe direction, and only a
     * positive match skips. The skip exists so an unchanged repeat run does not
     * rewrite the page into the position it already holds. */
    static String moveDecision(String requestedParentId, String currentParentId) {
        String requested = requestedParentId == null ? "" : requestedParentId.trim()
        if (requested.isEmpty()) {
            return MOVE_NOT_REQUESTED
        }
        String current = currentParentId == null ? "" : currentParentId.trim()
        if (!current.isEmpty() && current.equals(requested)) {
            return MOVE_ALREADY_THERE
        }
        return MOVE_REQUESTED
    }

    /* Three states and no fourth. They are strings rather than a JSON boolean with
     * a special case, because a browser that writes if (!body.parentApplied) reads
     * a mixed boolean-or-string field as a success - which is exactly the silent
     * mismatch this measurement exists to prevent. */
    static final String PARENT_APPLIED_TRUE = "true"
    static final String PARENT_APPLIED_FALSE = "false"
    static final String PARENT_APPLIED_UNKNOWN = "unknown"

    /* The verdict on the position, and it is a measurement or it is nothing.
     *
     * "true"    - the read-back answered and named the requested parent.
     * "false"   - the read-back answered and named something else, or nothing.
     * "unknown" - the read-back itself did not answer.
     *
     * A failed or empty read is never reported as a successful move, and never as
     * a failed one either: neither was measured, so neither is claimed. applied
     * stays null when this run named no parent, because then there is no question
     * to answer and the position was deliberately left alone.
     *
     * A move call that returned without throwing is a report about itself and is
     * deliberately not an input here. moveError only sharpens the wording of a
     * verdict that was measured either way. */
    static Map<String, Object> parentOutcome(String requestedParentId, boolean readBackOk,
                                             String actualParentId, String moveError) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("applied", null)
        out.put("reason", null)

        String requested = requestedParentId == null ? "" : requestedParentId.trim()
        if (requested.isEmpty()) {
            return out
        }

        String failure = moveError == null ? "" : moveError.trim()

        if (!readBackOk) {
            out.put("applied", PARENT_APPLIED_UNKNOWN)
            out.put("reason", "The report page was written, but its position could not be read back" +
                (failure.isEmpty() ? "" : " and the move reported \"" + failure + "\"") +
                ", so whether it sits under the parent page was not measured. Open the parent page and " +
                "check before relying on this run.")
            return out
        }

        String actual = actualParentId == null ? "" : actualParentId.trim()
        if (actual.equals(requested)) {
            out.put("applied", PARENT_APPLIED_TRUE)
            return out
        }

        out.put("applied", PARENT_APPLIED_FALSE)
        out.put("reason", "The report page was written, but it does not sit under the parent page that was " +
            "requested: it sits " + (actual.isEmpty() ? "at the top level of the space" : "under page " + actual) +
            "." + (failure.isEmpty() ? "" : " The move reported \"" + failure + "\"."))
        return out
    }

    static final int MAX_TITLE_CHARS = 255

    static final int MAX_PAYLOAD_CHARS = 4000000

    static final String NOT_APPLICABLE = "notApplicable"

    /* Written into every generated page and required on every update. A page
     * that does not carry it was not produced by this export, so its body is
     * never replaced - neither by a repeat run nor by a forged request. */
    static final String MARKER = "cfcon-app-footprint-export/1"

    /* Column headers are the contract. Both columns are located by NAME on read,
     * never by position, so inserting a column does not orphan a single note. */
    static final String COL_KEY = "App Key"
    static final String COL_DECISION = "Decision"

    /* State and annotation get one column each. Every column is located by name
     * on read, so this extra one orphans not a single decision. */
    static final String COL_NOTES = "Notes"

    static String str(Map<String, Object> source, String key, String fallback) {
        Object raw = source == null ? null : source.get(key)
        if (raw == null) {
            return fallback
        }
        String value = raw.toString().trim()
        return value.isEmpty() ? fallback : value
    }

    static long lng(Map<String, Object> source, String key) {
        Object raw = source == null ? null : source.get(key)
        if (raw instanceof Number) {
            return ((Number) raw).longValue()
        }
        if (raw == null) {
            return 0L
        }
        long parsed
        try {
            parsed = Long.parseLong(raw.toString().trim())
        } catch (NumberFormatException ignored) {
            parsed = 0L
        }
        return parsed
    }

    static boolean flag(Map<String, Object> source, String key) {
        Object raw = source == null ? null : source.get(key)
        if (raw instanceof Boolean) {
            return ((Boolean) raw).booleanValue()
        }
        return raw != null && raw.toString().trim().equalsIgnoreCase("true")
    }

    static String cell(String innerHtml) {
        return "<td><p>" + innerHtml + "</p></td>"
    }

    static String decisionCell(String decisionHtml) {
        return decisionHtml == null ? cell("&#160;") : "<td>" + decisionHtml + "</td>"
    }

    /* Confluence hands empty cells back self-closed after an editor round trip,
     * so both forms are matched. The self-closing alternative has to come first,
     * otherwise <td/> is consumed by the open-tag branch and swallows the row. */
    static final java.util.regex.Pattern TBODY = java.util.regex.Pattern.compile("(?s)<tbody[^>]*>(.*?)</tbody>")
    static final java.util.regex.Pattern ROW = java.util.regex.Pattern.compile("(?s)<tr[^>]*>(.*?)</tr>")
    static final java.util.regex.Pattern CELL = java.util.regex.Pattern.compile("(?s)<t[hd][^>]*/>|<t[hd][^>]*>(.*?)</t[hd]>")
    static final java.util.regex.Pattern TAG = java.util.regex.Pattern.compile("<[^>]+>")

    static String plainText(String cellHtml) {
        if (cellHtml == null) {
            return ""
        }
        String value = TAG.matcher(cellHtml).replaceAll(" ")
        value = value.replace("&nbsp;", " ").replace("&#160;", " ").replace("\u00A0", " ")
        value = value.replace("&lt;", "<").replace("&gt;", ">")
        value = value.replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        value = value.replace("&amp;", "&")
        return value.replaceAll("\\s+", " ").trim()
    }

    /* Whitespace, a non-breaking space and the wrappers an editor leaves behind
     * carry no decision. Anything else that is still a tag does: a status
     * lozenge, an image, an emoticon, a link. */
    static final java.util.regex.Pattern LAYOUT_TAG = java.util.regex.Pattern.compile("(?i)</?(?:p|br|div|span)(?:\\s[^>]*)?/?>")

    /* A cell is empty only when it holds neither text nor element content.
     * Deciding that on the plain text alone dropped every cell whose markup
     * carries no text node, and the row was not even counted as read. */
    static boolean isEmptyCell(String cellHtml) {
        if (cellHtml == null) {
            return true
        }
        if (!plainText(cellHtml).isEmpty()) {
            return false
        }
        String rest = LAYOUT_TAG.matcher(cellHtml).replaceAll("")
        rest = rest.replace("&nbsp;", "").replace("&#160;", "").replace("\u00A0", "")
        return rest.trim().isEmpty()
    }

    /* The placeholder written into a row that carries no decision: a grey status
     * lozenge the administrator edits instead of building one. The Confluence
     * status macro takes a colour and a title and carries no body. */
    static final String DECISION_SEED =
        "<ac:structured-macro ac:name=\"status\" ac:schema-version=\"1\">" +
        "<ac:parameter ac:name=\"colour\">Grey</ac:parameter>" +
        "<ac:parameter ac:name=\"title\">TBD</ac:parameter>" +
        "</ac:structured-macro>"

    static final java.util.regex.Pattern MACRO_ID = java.util.regex.Pattern.compile("\\s+ac:macro-id=\"[^\"]*\"")

    /* The seed is this export's own markup, never an administrator's note, so it
     * reads back as no decision. An editor round trip stamps a macro-id onto
     * every macro and may wrap the cell in a paragraph, so the comparison is made
     * on the normalised form. Change the colour or the title and it is a decision
     * again, carried over verbatim like any other. */
    static boolean isDecisionSeed(String cellHtml) {
        if (cellHtml == null) {
            return false
        }
        String value = cellHtml.trim()
        if (value.startsWith("<p>") && value.endsWith("</p>")) {
            value = value.substring(3, value.length() - 4).trim()
        }
        value = MACRO_ID.matcher(value).replaceAll("")
        return value.replaceAll(">\\s+<", "><").trim() == DECISION_SEED
    }

    static List<String> cellsOf(String rowHtml) {
        List<String> cells = new ArrayList<String>()
        if (rowHtml == null) {
            return cells
        }
        java.util.regex.Matcher matcher = CELL.matcher(rowHtml)
        while (matcher.find()) {
            String inner = matcher.group(1)
            cells.add(inner == null ? "" : inner)
        }
        return cells
    }

    static int headerIndex(List<String> header, String name) {
        for (int i = 0; i < header.size(); i++) {
            if (plainText(header.get(i)).equalsIgnoreCase(name)) {
                return i
            }
        }
        return -1
    }

    /* Exception class plus message. Both the decision read and the write path
     * report a failure in exactly this wording. */
    static String errorDetail(Throwable error) {
        String detail = error.getClass().getSimpleName()
        String message = error.getMessage()
        if (message != null && !message.trim().isEmpty()) {
            detail = detail + ": " + message.trim()
        }
        return detail
    }

    /* Reads every decision table on the page, not just the first one: the
     * orphaned-decision table is a second table and its notes have to survive
     * as well. Anything unexpected is FAILED, never an empty success. */
    static DecisionRead parseDecisions(String storage) {
        DecisionRead read = new DecisionRead()

        try {
            if (storage == null || storage.trim().isEmpty()) {
                return read.fail("The existing page has an empty body. It was not produced by this export, so it is not overwritten.")
            }
            if (!storage.contains(MARKER)) {
                return read.fail("The existing page does not carry the export marker \"" + MARKER + "\". It was not produced by this export, so it is not overwritten.")
            }

            int tablesMatched = 0
            java.util.regex.Matcher bodyMatcher = TBODY.matcher(storage)

            while (bodyMatcher.find()) {
                List<String> rows = new ArrayList<String>()
                java.util.regex.Matcher rowMatcher = ROW.matcher(bodyMatcher.group(1))
                while (rowMatcher.find()) {
                    rows.add(rowMatcher.group(1))
                }
                if (rows.isEmpty()) {
                    continue
                }

                List<String> header = cellsOf(rows.get(0))
                int keyIndex = headerIndex(header, COL_KEY)
                int decisionIndex = headerIndex(header, COL_DECISION)
                if (keyIndex < 0 || decisionIndex < 0) {
                    continue
                }
                tablesMatched++

                int required = Math.max(keyIndex, decisionIndex) + 1
                for (int i = 1; i < rows.size(); i++) {
                    List<String> cells = cellsOf(rows.get(i))
                    if (cells.isEmpty()) {
                        continue
                    }
                    if (cells.size() < required) {
                        return read.fail("Row " + String.valueOf(i) + " of a decision table carries " + String.valueOf(cells.size()) +
                            " cell(s) where " + String.valueOf(required) + " are needed. The table structure was changed; nothing is written.")
                    }

                    String key = plainText(cells.get(keyIndex))
                    String decisionHtml = cells.get(decisionIndex).trim()
                    if (key.isEmpty() || isEmptyCell(decisionHtml) || isDecisionSeed(decisionHtml)) {
                        continue
                    }
                    if (read.decisions.containsKey(key)) {
                        return read.fail("App key \"" + key + "\" carries more than one decision on the existing page. That is ambiguous; nothing is written.")
                    }
                    read.decisions.put(key, decisionHtml)
                }
            }

            if (tablesMatched == 0) {
                return read.fail("No table with the columns \"" + COL_KEY + "\" and \"" + COL_DECISION +
                    "\" was found on the existing page. The read is inconclusive; nothing is written.")
            }

            read.outcome = DecisionRead.PARSED
            return read
        } catch (Throwable error) {
            return read.fail("The decision read failed (" + errorDetail(error) + "); nothing is written.")
        }
    }

    static Map<String, Object> sub(Map<String, Object> source, String key) {
        Object raw = source == null ? null : source.get(key)
        return raw instanceof Map ? copyEntries(((Map<?, ?>) raw).entrySet()) : new LinkedHashMap<String, Object>()
    }

    static List<Map<String, Object>> rowsOf(Map<String, Object> source, String key) {
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>()
        Object raw = source == null ? null : source.get(key)
        if (!(raw instanceof List)) {
            return result
        }
        Iterator<?> elements = ((List<?>) raw).iterator()
        while (elements.hasNext()) {
            Object element = elements.next()
            if (element instanceof Map) {
                result.add(copyEntries(((Map<?, ?>) element).entrySet()))
            }
        }
        return result
    }

    protected static Map<String, Object> copyEntries(Set<? extends Map.Entry<?, ?>> entries) {
        Map<String, Object> result = new LinkedHashMap<String, Object>()
        Iterator<? extends Map.Entry<?, ?>> cursor = entries.iterator()
        while (cursor.hasNext()) {
            Map.Entry<?, ?> entry = cursor.next()
            Object rawKey = entry.getKey()
            if (rawKey != null) {
                result.put(rawKey.toString(), entry.getValue())
            }
        }
        return result
    }

    protected static void collectOrphans(List<Map<String, Object>> apps, DecisionRead read, ExportOutcome outcome) {
        Set<String> knownKeys = new LinkedHashSet<String>()
        Iterator<Map<String, Object>> appCursor = apps.iterator()
        while (appCursor.hasNext()) {
            Map<String, Object> app = appCursor.next()
            String pluginKey = str(app, "pluginKey", "")
            if (!pluginKey.isEmpty()) {
                knownKeys.add(pluginKey)
            }
        }
        Iterator<String> decisionKeys = read.decisions.keySet().iterator()
        while (decisionKeys.hasNext()) {
            String key = decisionKeys.next()
            if (!knownKeys.contains(key)) {
                outcome.orphanKeys.add(key)
            }
        }
    }

    static Map<String, Object> pageSearchPayload(String spaceKey, Map<String, Object> found) {
        Map<String, Object> payload = new LinkedHashMap<String, Object>()
        payload.put("ok", Boolean.TRUE)
        payload.put("action", "pages")
        payload.put("spaceKey", spaceKey)
        payload.put("pages", found.get("pages"))
        payload.put("truncated", found.get("truncated"))
        return payload
    }

    static Locale exportNumberLocale(Map<String, Object> options) {
        String numbers = str(options, "numbers", "de").toLowerCase(Locale.ROOT)
        return numbers == "en" ? Locale.ENGLISH : Locale.GERMANY
    }

    static PageExportInput exportInput(Map<String, Object> request) {
        Map<String, Object> options = sub(request, "options")
        PageExportInput input = new PageExportInput()
        input.spaceKey = str(request, "spaceKey", "")
        input.title = str(request, "title", "")
        input.parentId = str(request, "parentPageId", "").trim()
        input.parentTitle = str(request, "parentTitle", "").trim()
        input.numberLocale = exportNumberLocale(options)
        return input
    }

    /* Product-specific space validation remains at the original call sites. */
    static String exportProblem(String title, String parentId, String parentTitle, Map<String, Object> request) {
        if (title.isEmpty()) {
            return "No page title was given."
        }
        /* Exactly one parent instruction, never two. A picked page and a typed title
         * can disagree, and guessing which one the administrator meant is how a
         * report lands somewhere nobody looks. The request is refused instead. */
        String parentProblem = parentProblem(parentId, parentTitle, title)
        if (!parentProblem.isEmpty()) {
            return parentProblem
        }
        if (title.length() > MAX_TITLE_CHARS) {
            return "The page title exceeds " + String.valueOf(MAX_TITLE_CHARS) + " characters."
        }
        if (rowsOf(request, "apps").isEmpty()) {
            return "The export payload carries no apps. Nothing is written."
        }
        return ""
    }

    static Map<String, Object> readRefusal(DecisionRead read, String spaceKey, String title, long started) {
        Map<String, Object> refusal = new LinkedHashMap<String, Object>()
        refusal.put("ok", Boolean.FALSE)
        refusal.put("written", Boolean.FALSE)
        refusal.put("stage", "read")
        refusal.put("error", read.reason)
        refusal.put("decisionRead", read.outcome)
        refusal.put("decisionReadDetail", read.asMap())
        refusal.put("spaceKey", spaceKey)
        refusal.put("title", title)
        refusal.put("executionMs", Long.valueOf(System.currentTimeMillis() - started))
        return refusal
    }

    static void appendDecisionResult(Map<String, Object> response, String moveDecision, Map<String, Object> parentVerdict,
                                     DecisionRead read, ExportOutcome outcome, long started) {
        response.put("parentMove", moveDecision)
        response.put("parentApplied", parentVerdict.get("applied"))
        response.put("parentAppliedReason", parentVerdict.get("reason"))
        response.put("decisionRead", read.outcome)
        response.put("decisionReadDetail", read.asMap())
        response.put("decisionsRead", Integer.valueOf(outcome.decisionsRead))
        response.put("decisionsCarried", Integer.valueOf(outcome.decisionsCarried))
        response.put("orphanedDecisions", Integer.valueOf(outcome.orphanKeys.size()))
        response.put("orphanedKeys", outcome.orphanKeys)
        response.put("warnings", outcome.warnings)
        response.put("executionMs", Long.valueOf(System.currentTimeMillis() - started))
    }

    static Map<String, Object> appIdentity(String key, String name, String vendor, String version,
                                           boolean enabled, Boolean systemProvided) {
        Map<String, Object> row = new LinkedHashMap<String, Object>()
        row.put("pluginKey", key)
        row.put("displayName", name)
        row.put("vendor", vendor)
        row.put("version", version)
        row.put("enabled", Boolean.valueOf(enabled))
        row.put("systemProvided", systemProvided)
        return row
    }
}

/* Parsed export fields, before either endpoint runs its product-specific checks. */
class PageExportInput {
    String spaceKey
    String title
    String parentId
    String parentTitle
    Locale numberLocale
}
