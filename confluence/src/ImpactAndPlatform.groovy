

/* =============================================================================
 * DTOs
 * ========================================================================== */

class ExtensionModuleInfo {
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

class MacroFootprint {
    String source

    /* OP-1066. Cfp.FROM_DESCRIPTOR or Cfp.FROM_CATALOG. Defaulted to the
     * descriptor because every macro found before this existed came from there,
     * so an unset value can never silently claim the wider provenance. */
    String nameSource = Cfp.FROM_DESCRIPTOR
    String macroName
    String displayName
    String descriptorName
    Boolean moduleEnabled
    boolean hidden
    String description
    String bodyType
    int parameterCount

    Set<String> aliases = new TreeSet<String>()
    Set<String> categories = new TreeSet<String>()

    Set<String> currentContentIds = new HashSet<String>()
    Set<String> currentSpaceKeys = new TreeSet<String>()
    Map<String, String> currentContentTypeById = new HashMap<String, String>()

    Set<String> archivedContentIds = new HashSet<String>()
    Set<String> archivedSpaceKeys = new TreeSet<String>()
    Map<String, String> archivedContentTypeById = new HashMap<String, String>()

    Set<String> otherContentIds = new HashSet<String>()

    String usageState = Cfp.DISABLED
    Set<String> scannedNames = new TreeSet<String>()
    List<String> diagnostics = new ArrayList<String>()

    int getCurrentContentCount() { return currentContentIds.size() }
    int getArchivedContentCount() { return archivedContentIds.size() }
    int getOtherContentCount() { return otherContentIds.size() }
    int getCurrentSpaceCount() { return currentSpaceKeys.size() }
    int getArchivedSpaceCount() { return archivedSpaceKeys.size() }

    int getTotalContentCount() {
        Set<String> ids = new HashSet<String>()
        ids.addAll(currentContentIds)
        ids.addAll(archivedContentIds)
        ids.addAll(otherContentIds)
        return ids.size()
    }

    boolean isMeasured() {
        return usageState == Cfp.MEASURED || usageState == Cfp.PARTIAL
    }

    boolean isCurrentlyUsed() {
        return isMeasured() && !currentContentIds.isEmpty()
    }

    boolean isArchivedUsed() {
        return isMeasured() && !archivedContentIds.isEmpty()
    }

    Map<String, Integer> getCurrentContentTypeCounts() {
        return buildTypeCounts(currentContentTypeById)
    }

    Map<String, Integer> getArchivedContentTypeCounts() {
        return buildTypeCounts(archivedContentTypeById)
    }

    private static Map<String, Integer> buildTypeCounts(Map<String, String> values) {
        Map<String, Integer> counts = new HashMap<String, Integer>()
        for (Iterator<String> rawIterator = values.values().iterator(); rawIterator.hasNext(); ) {
            String raw = rawIterator.next()
            String type = raw == null || raw.trim().isEmpty() ? "unknown" : raw
            Integer seen = counts.get(type)
            counts.put(type, seen == null ? 1 : seen + 1)
        }
        List<Map.Entry<String, Integer>> entries = new ArrayList<Map.Entry<String, Integer>>(counts.entrySet())
        entries.sort { Map.Entry<String, Integer> a, Map.Entry<String, Integer> b ->
            int byCount = Integer.compare(b.getValue(), a.getValue())
            if (byCount != 0) {
                return byCount
            }
            return a.getKey().compareToIgnoreCase(b.getKey())
        }
        Map<String, Integer> result = new LinkedHashMap<String, Integer>()
        for (Iterator<Map.Entry<String, Integer>> entryIterator = entries.iterator(); entryIterator.hasNext(); ) {
            Map.Entry<String, Integer> entry = entryIterator.next()
            result.put(entry.getKey(), entry.getValue())
        }
        return result
    }

    Map<String, Object> asMap(boolean includeArchived = false) {
        return [
            source: source,
            macroName: macroName,
            displayName: displayName,
            descriptorName: descriptorName,
            moduleEnabled: moduleEnabled,
            hidden: hidden,
            description: description,
            bodyType: bodyType,
            parameterCount: parameterCount,
            aliases: new ArrayList<String>(aliases),
            categories: new ArrayList<String>(categories),
            usageState: usageState,
            current: [
                used: isCurrentlyUsed(),
                contentCount: getCurrentContentCount(),
                spaceCount: getCurrentSpaceCount(),
                spaceKeys: new ArrayList<String>(currentSpaceKeys),
                contentTypes: getCurrentContentTypeCounts()
            ] as LinkedHashMap,
            archived: [
                state: includeArchived ? usageState : Cfp.DISABLED,
                used: includeArchived ? isArchivedUsed() : null,
                contentCount: includeArchived ? getArchivedContentCount() : null,
                spaceCount: includeArchived ? getArchivedSpaceCount() : null,
                spaceKeys: includeArchived ? new ArrayList<String>(archivedSpaceKeys) : null,
                contentTypes: includeArchived ? getArchivedContentTypeCounts() : null
            ] as LinkedHashMap,
            otherContentCount: getOtherContentCount(),
            totalContentCount: getTotalContentCount(),
            scannedNames: new ArrayList<String>(scannedNames),
            diagnostics: diagnostics
        ] as LinkedHashMap
    }
}

class AppFootprint {
    String displayName
    String descriptorName
    String i18nNameKey
    String pluginKey
    String vendor
    String vendorUrl
    String version
    Boolean systemProvided
    boolean enabled
    String state

    List<ExtensionModuleInfo> modules = new ArrayList<ExtensionModuleInfo>()
    List<MacroFootprint> macros = new ArrayList<MacroFootprint>()
    List<String> diagnostics = new ArrayList<String>()

    /* The deliberate subset of diagnostics. diagnostics stays the complete list,
     * so every existing counter and every existing gate keeps its meaning. */
    List<String> observations = new ArrayList<String>()

    int enabledModuleCount
    int enabledMacroCount
    Map<String, Integer> categoryCounts = new TreeMap<String, Integer>()
    Map<String, Integer> moduleTypeCounts = new LinkedHashMap<String, Integer>()
    int currentUsedMacroCount
    int archivedUsedMacroCount
    int currentUniqueContentCount
    int archivedUniqueContentCount
    int otherUniqueContentCount
    long currentAssociations
    long archivedAssociations
    long otherAssociations
    int currentSpaceCount
    int archivedSpaceCount
    boolean currentUsagePartial
    boolean archivedUsagePartial
    int diagnosticCount
    int observationCount

    /* OP-1066. Whether the instance-wide macro catalogue answered for this run,
     * and how many names it contributed to this app. TRUE means it answered, even
     * when it contributed nothing; FALSE means it did not, and null means it was
     * never asked. The three cases have to stay apart, because they are the
     * difference between a measured zero and an unasked one. */
    Boolean macroCatalogConsulted
    int catalogMacroCount

    /* A macro host whose macros the descriptor walk cannot see, with no catalogue
     * to fall back on. The content index is queried once per known macro name, so
     * an app in this state had no name searched for at all and its macro figures
     * are unasked rather than unfound. */
    boolean macroEnumerationNarrowed() {
        return categoryCount("Macros") > 0 && macros.isEmpty() && macroCatalogConsulted != Boolean.TRUE
    }

    void finish() {
        enabledModuleCount = 0
        enabledMacroCount = 0
        categoryCounts.clear()
        Map<String, Integer> byType = new HashMap<String, Integer>()

        for (Iterator<ExtensionModuleInfo> moduleIterator = modules.iterator(); moduleIterator.hasNext(); ) {
            ExtensionModuleInfo module = moduleIterator.next()
            if (module.enabled == Boolean.TRUE) {
                enabledModuleCount++
                Integer cat = categoryCounts.get(module.category)
                categoryCounts.put(module.category, cat == null ? 1 : cat + 1)
                Integer type = byType.get(module.descriptorName)
                byType.put(module.descriptorName, type == null ? 1 : type + 1)
            }
        }

        List<Map.Entry<String, Integer>> typeEntries = new ArrayList<Map.Entry<String, Integer>>(byType.entrySet())
        typeEntries.sort { Map.Entry<String, Integer> a, Map.Entry<String, Integer> b ->
            int byCount = Integer.compare(b.getValue(), a.getValue())
            if (byCount != 0) {
                return byCount
            }
            return a.getKey().compareToIgnoreCase(b.getKey())
        }
        moduleTypeCounts = new LinkedHashMap<String, Integer>()
        for (Iterator<Map.Entry<String, Integer>> entryIterator = typeEntries.iterator(); entryIterator.hasNext(); ) {
            Map.Entry<String, Integer> entry = entryIterator.next()
            moduleTypeCounts.put(entry.getKey(), entry.getValue())
        }

        Set<String> currentIds = new HashSet<String>()
        Set<String> archivedIds = new HashSet<String>()
        Set<String> otherIds = new HashSet<String>()
        Set<String> currentSpaces = new HashSet<String>()
        Set<String> archivedSpaces = new HashSet<String>()

        currentUsedMacroCount = 0
        archivedUsedMacroCount = 0
        currentAssociations = 0L
        archivedAssociations = 0L
        otherAssociations = 0L
        currentUsagePartial = false
        archivedUsagePartial = false
        diagnosticCount = diagnostics.size()
        observationCount = observations.size()

        for (Iterator<MacroFootprint> macroIterator = macros.iterator(); macroIterator.hasNext(); ) {
            MacroFootprint macro = macroIterator.next()
            if (macro.moduleEnabled == Boolean.TRUE) {
                enabledMacroCount++
            }
            if (macro.isCurrentlyUsed()) {
                currentUsedMacroCount++
            }
            if (macro.isArchivedUsed()) {
                archivedUsedMacroCount++
            }
            if (macro.usageState != Cfp.MEASURED) {
                currentUsagePartial = true
                archivedUsagePartial = true
            }
            currentAssociations += macro.getCurrentContentCount()
            archivedAssociations += macro.getArchivedContentCount()
            otherAssociations += macro.getOtherContentCount()
            currentIds.addAll(macro.currentContentIds)
            archivedIds.addAll(macro.archivedContentIds)
            otherIds.addAll(macro.otherContentIds)
            currentSpaces.addAll(macro.currentSpaceKeys)
            archivedSpaces.addAll(macro.archivedSpaceKeys)
            diagnosticCount += macro.diagnostics.size()
        }

        currentUniqueContentCount = currentIds.size()
        archivedUniqueContentCount = archivedIds.size()
        otherUniqueContentCount = otherIds.size()
        currentSpaceCount = currentSpaces.size()
        archivedSpaceCount = archivedSpaces.size()

        /* Cross-check the descriptor class name heuristic against the macro enumeration.
         * Both sides are restricted to ENABLED modules: categoryCounts above skips
         * modules that are not enabled, so the enumeration side is enabledMacroCount and
         * not macros.size() - comparing against the full list would fire on every app
         * that ships a disabled macro module. diagnosticCount is already assigned above,
         * so it is incremented here to keep the JSON/CSV/HTML counters consistent. */
        /* OP-1066 widened the right-hand side. A macro whose name came from the
         * instance-wide catalogue has no enabled module of its own and never will,
         * so counting only enabledMacroCount would report a gap against every host
         * module the catalogue had just explained. */
        int classifiedMacroModules = categoryCount("Macros")
        if (classifiedMacroModules != enabledMacroCount + catalogMacroCount) {
            /* Nothing failed here, so this is an observation and not a suppressed
             * read error. It names the descriptor classes it counted, bounded the
             * way the macro name collision bounds its list, because "6 against 4"
             * on its own leaves the administrator no way to tell a real gap from a
             * false positive. */
            List<String> classifiedDescriptors = new ArrayList<String>()
            for (Iterator<ExtensionModuleInfo> moduleIterator = modules.iterator(); moduleIterator.hasNext(); ) {
                ExtensionModuleInfo module = moduleIterator.next()
                if (module.enabled == Boolean.TRUE && "Macros" == module.category &&
                    module.descriptorName != null && !classifiedDescriptors.contains(module.descriptorName)) {
                    classifiedDescriptors.add(module.descriptorName)
                }
            }
            Cfp.observe(diagnostics, observations, "macro cross-check: " + classifiedMacroModules +
                " enabled module(s) classified as \"Macros\", " + enabledMacroCount +
                " macro(s) enumerated from descriptors and " + catalogMacroCount +
                " from the instance-wide catalogue. Classified by descriptor class: " +
                Cfp.nameList(classifiedDescriptors) +
                " - the enumeration or the class name classification may be incomplete")
            diagnosticCount++
            observationCount++
        }
    }

    boolean hasCurrentFootprint() {
        return currentUsedMacroCount > 0
    }

    boolean hasArchivedFootprint() {
        return archivedUsedMacroCount > 0
    }

    int categoryCount(String category) {
        Integer value = categoryCounts.get(category)
        return value == null ? 0 : value.intValue()
    }

    int getProvidedBlueprintCount() {
        return categoryCount("Blueprints") + categoryCount("Space Blueprints")
    }

    int getProvidedTemplateCount() {
        return categoryCount("Content Templates") + categoryCount("Templates")
    }

    int getCustomContentModuleCount() {
        return categoryCount("Custom Content")
    }

    boolean hasInventoryOnlyPersistenceSignals() {
        return getProvidedBlueprintCount() > 0 || getProvidedTemplateCount() > 0 || getCustomContentModuleCount() > 0
    }

    List<ExtensionModuleInfo> getPersistenceModules() {
        List<ExtensionModuleInfo> result = new ArrayList<ExtensionModuleInfo>()
        for (Iterator<ExtensionModuleInfo> moduleIterator = modules.iterator(); moduleIterator.hasNext(); ) {
            ExtensionModuleInfo module = moduleIterator.next()
            if (module.enabled != Boolean.TRUE) {
                continue
            }
            if (module.category in ["Blueprints", "Space Blueprints", "Content Templates", "Templates", "Custom Content"]) {
                result.add(module)
            }
        }
        return result
    }

    Map<String, Object> asMap(boolean includeModules, ImpactAssessment impact,
                              boolean includeArchived = false) {
        List<Map<String, Object>> macroMaps = new ArrayList<Map<String, Object>>()
        for (Iterator<MacroFootprint> macroIterator = macros.iterator(); macroIterator.hasNext(); ) {
            MacroFootprint macro = macroIterator.next()
            macroMaps.add(macro.asMap(includeArchived))
        }

        List<Map<String, Object>> persistenceMaps = new ArrayList<Map<String, Object>>()
        for (Iterator<ExtensionModuleInfo> moduleIterator = getPersistenceModules().iterator();
             moduleIterator.hasNext(); ) {
            ExtensionModuleInfo module = moduleIterator.next()
            persistenceMaps.add(module.asMap())
        }

        Map<String, Object> result = [
            displayName: displayName,
            descriptorName: descriptorName,
            i18nNameKey: i18nNameKey,
            pluginKey: pluginKey,
            vendor: vendor,
            vendorUrl: vendorUrl,
            version: version,
            systemProvided: systemProvided,
            enabled: enabled,
            state: state,
            impact: impact.asMap(),
            capabilities: [
                moduleCount: modules.size(),
                enabledModuleCount: enabledModuleCount,
                providedMacros: macros.size(),
                enabledMacros: enabledMacroCount,
                providedBlueprints: getProvidedBlueprintCount(),
                providedTemplates: getProvidedTemplateCount(),
                customContentModules: getCustomContentModuleCount(),
                categories: categoryCounts,
                moduleTypes: moduleTypeCounts
            ] as LinkedHashMap,
            currentFootprint: [
                detected: hasCurrentFootprint(),
                partial: currentUsagePartial,
                usedMacros: currentUsedMacroCount,
                uniqueContent: currentUniqueContentCount,
                macroContentAssociations: currentAssociations,
                affectedSpaces: currentSpaceCount
            ] as LinkedHashMap,
            archivedFootprint: [
                state: includeArchived ?
                    (archivedUsagePartial ? Cfp.PARTIAL : Cfp.MEASURED) : Cfp.DISABLED,
                detected: includeArchived ? hasArchivedFootprint() : null,
                partial: includeArchived ? archivedUsagePartial : null,
                usedMacros: includeArchived ? archivedUsedMacroCount : null,
                uniqueContent: includeArchived ? archivedUniqueContentCount : null,
                macroContentAssociations: includeArchived ? archivedAssociations : null,
                affectedSpaces: includeArchived ? archivedSpaceCount : null
            ] as LinkedHashMap,
            otherUniqueContent: otherUniqueContentCount,
            otherMacroContentAssociations: otherAssociations,
            macros: macroMaps,
            persistenceCapabilities: persistenceMaps,
            diagnostics: diagnostics
        ] as LinkedHashMap

        if (includeModules) {
            List<Map<String, Object>> moduleMaps = new ArrayList<Map<String, Object>>()
            for (Iterator<ExtensionModuleInfo> moduleIterator = modules.iterator(); moduleIterator.hasNext(); ) {
                ExtensionModuleInfo module = moduleIterator.next()
                moduleMaps.add(module.asMap())
            }
            result.put("modules", moduleMaps)
        }
        return result
    }
}


/* =============================================================================
 * Analysis helpers
 * ========================================================================== */

class ImpactAnalyzer {

    static ImpactAssessment special(String level, String label, int rank, String reason) {
        ImpactAssessment result = new ImpactAssessment()
        result.level = level
        result.label = label
        result.rank = rank
        result.reasons.add(reason)
        return result
    }

    static ImpactAssessment assessConfluence(
        AppFootprint app,
        boolean usageScanned,
        boolean archivedUsageScanned,
        Long currentContentTotal,
        Long currentSpaceTotal,
        boolean inventoryIncomplete
    ) {
        if (!usageScanned) {
            return special("NOT_SCANNED", "Usage not scanned", 1,
                "Macro usage scanning was disabled.")
        }

        List<ImpactDimension> dimensions = new ArrayList<ImpactDimension>()
        dimensions.add(new ImpactDimension(
            "currentContent", "Current content reach",
            app.currentUniqueContentCount, currentContentTotal, app.currentUsagePartial))
        dimensions.add(new ImpactDimension(
            "currentAssociations", "Current macro association density",
            app.currentAssociations, currentContentTotal, app.currentUsagePartial))
        dimensions.add(new ImpactDimension(
            "currentSpaces", "Current space reach",
            app.currentSpaceCount, currentSpaceTotal, app.currentUsagePartial))

        ImpactAssessment measured = ImpactPolicy.assess(
            dimensions, inventoryIncomplete || app.currentUsagePartial)
        boolean archivedIncomplete = !archivedUsageScanned || app.archivedUsagePartial
        if (measured.rank >= 4) {
            measured.partial = measured.partial || archivedIncomplete
            return measured
        }
        if (measured.level == "REVIEW_REQUIRED") {
            return measured
        }
        /* OP-1066. Ahead of every remaining branch, and deliberately ahead of the
         * archived one: an app whose macro names were never known is not a weaker
         * case of an incomplete archived scan, it is a case where nothing was
         * asked. Before this branch existed, such an app reached the closing
         * verdict below and read as a decommission candidate carrying nothing but
         * zeros. That it did not happen on the instance this was found on was luck
         * - the archived branch caught it first. */
        if (app.macroEnumerationNarrowed()) {
            ImpactAssessment narrowed = special("REVIEW_REQUIRED", "Review required", 2,
                "The app registers a macro host but declares no macro as a plugin module, and the " +
                "instance-wide macro catalogue did not answer. The content index is queried once per " +
                "known macro name, so no name was searched for. The macro figures of this app are not " +
                "measured and are not a zero.")
            narrowed.partial = true
            return narrowed
        }
        if (app.hasArchivedFootprint()) {
            ImpactAssessment legacy = special("LEGACY_ONLY", "Legacy only", 3,
                "No current macro footprint was detected, but archived content still depends on the app.")
            legacy.partial = archivedIncomplete
            return legacy
        }
        if (archivedIncomplete) {
            ImpactAssessment review = special("REVIEW_REQUIRED", "Review required", 2,
                "Archived macro usage was not completely measured; a zero footprint is not established.")
            review.partial = true
            return review
        }
        if (app.hasInventoryOnlyPersistenceSignals()) {
            return special("REVIEW_REQUIRED", "Review required", 2,
                "The app provides blueprint, template or custom-content capabilities whose persisted usage cannot be determined generically.")
        }
        measured.reasons.clear()
        measured.reasons.add("No generic macro/configuration footprint was detected. Runtime, UI, REST or proprietary app usage is still possible.")
        return measured
    }
}

class Analyzer {

    static ImpactAssessment assessImpact(
        AppFootprint app,
        boolean usageScanned,
        boolean archivedUsageScanned,
        Long currentContentTotal,
        Long currentSpaceTotal,
        boolean inventoryIncomplete
    ) {
        return ImpactAnalyzer.assessConfluence(
            app, usageScanned, archivedUsageScanned,
            currentContentTotal, currentSpaceTotal, inventoryIncomplete)
    }

    static boolean scanMacroName(
        SearchManager searchManager,
        MacroFootprint macro,
        String searchName,
        Set<String> currentSpaceKeys,
        Set<String> archivedSpaceKeys,
        boolean includeArchived
    ) {
        if (searchName == null || searchName.trim().isEmpty()) {
            return true
        }

        final String contentIdField = SearchFieldMappings.CONTENT_ID.getName()
        final String spaceKeyField = SearchFieldMappings.SPACE_KEY.getName()
        final String typeField = SearchFieldMappings.TYPE.getName()

        final Set<String> requestedFields = new LinkedHashSet<String>()
        requestedFields.add(contentIdField)
        requestedFields.add(spaceKeyField)
        requestedFields.add(typeField)

        final MacroFootprint target = macro
        final Set<String> currentSpaces = currentSpaceKeys
        final Set<String> archivedSpaces = archivedSpaceKeys
        final boolean collectArchived = includeArchived

        try {
            searchManager.scan(
                Collections.singletonList(Index.CONTENT),
                new MacroUsageQuery(searchName),
                requestedFields,
                new Consumer<Map<String, String[]>>() {
                    @Override
                    void accept(Map<String, String[]> document) {
                        String contentId = Cfp.firstValue(document, contentIdField)
                        if (contentId == null || contentId.trim().isEmpty()) {
                            return
                        }

                        String spaceKey = Cfp.firstValue(document, spaceKeyField)
                        String contentType = Cfp.firstValue(document, typeField)

                        if (spaceKey != null && currentSpaces.contains(spaceKey)) {
                            target.currentContentIds.add(contentId)
                            target.currentSpaceKeys.add(spaceKey)
                            if (contentType != null && !contentType.trim().isEmpty()) {
                                target.currentContentTypeById.put(contentId, contentType)
                            }
                            return
                        }

                        if (spaceKey != null && archivedSpaces.contains(spaceKey)) {
                            if (collectArchived) {
                                target.archivedContentIds.add(contentId)
                                target.archivedSpaceKeys.add(spaceKey)
                                if (contentType != null && !contentType.trim().isEmpty()) {
                                    target.archivedContentTypeById.put(contentId, contentType)
                                }
                            }
                            return
                        }

                        target.otherContentIds.add(contentId)
                    }
                }
            )
            target.scannedNames.add(searchName)
            return true
        } catch (Exception error) {
            Cfp.note(target.diagnostics, "macro usage scan '" + searchName + "'", error)
            return false
        }
    }

    /* Parent page candidates by title, inside one space. The previous version
     * offered only getPage(spaceKey, title), an exact match, so typing
     * "footprint" never found "Confluence App Footprint - Executive Summary".
     * That exact lookup is kept and stays the first entry, so nothing it used to
     * find is lost; everything after it comes from the content index.
     *
     * Every type used here was read with javap against Confluence 10.2.10, and
     * the call shape is the one scanMacroName already uses:
     * scan(List<Index>, SearchQuery, Set<String>, Consumer<Map<String,String[]>>).
     * PageService reads each hit back as the same persistence Page type used by
     * the established export path.
     *
     * Whole words, and a trailing star on the last token only. A LEADING star is
     * deliberately absent: its behaviour on a tokenised field is not documented,
     * and an undocumented wildcard is not something this endpoint ships.
     *
     * The index supplies content ids and nothing else. Title and space of every
     * hit are read back through PageService's id locator, so what the
     * administrator sees comes from the database - an index entry may name a page
     * that was deleted or moved since it was written, and a hit that no longer
     * resolves, or resolves into another space, is dropped rather than offered.
     *
     * A search that throws is reported as a failed search. "No such page" is said
     * only when the search answered and named nothing: the caller answers a miss
     * by creating a page, and a swallowed error would create a duplicate. */
    static Map<String, Object> searchPagesByTitle(SearchManager searchManager, PageService pageService,
                                                  String spaceKey, String query, int limit) {
        Map<String, Object> result = new LinkedHashMap<String, Object>()
        List<Map<String, Object>> pages = new ArrayList<Map<String, Object>>()
        result.put("ok", Boolean.FALSE)
        result.put("error", null)
        result.put("pages", pages)
        result.put("truncated", Boolean.FALSE)

        Set<String> takenIds = new LinkedHashSet<String>()

        /* The exact hit first. It is the one title lookup in this file with a
         * documented null contract, and it stays on top so a title that is
         * already correct is always the first thing offered. */
        try {
            Page exact = pageService.getTitleAndSpaceKeyPageLocator(spaceKey, query).getPage()
            if (exact != null && takenIds.add(exact.getIdAsString())) {
                pages.add(pageRow(exact))
            }
        } catch (Exception error) {
            result.put("error", "The page \"" + query + "\" could not be looked up in \"" + spaceKey + "\" (" +
                PageExport.errorDetail(error) + "). That is a failed read, not a space without that page.")
            return result
        }

        List<String> tokens = PageExport.titleTokens(query)
        if (tokens.isEmpty()) {
            /* Punctuation only - there is no word to search for. The exact hit
             * above, if there was one, still stands. */
            result.put("ok", Boolean.TRUE)
            return result
        }

        final String contentIdField = SearchFieldMappings.CONTENT_ID.getName()
        final Set<String> requestedFields = new LinkedHashSet<String>()
        requestedFields.add(contentIdField)

        /* Four times the visible cap, so hits that resolve to null or into another
         * space can be dropped without emptying the list. Collection stops there;
         * seen keeps counting, which is how truncation is told apart from a result
         * set that simply fits. */
        final int idCap = limit * 4
        final List<String> hitIds = new ArrayList<String>()
        final int[] seen = new int[1]

        try {
            List<SearchQuery> clauses = new ArrayList<SearchQuery>()
            clauses.add(new ContentTypeQuery(ContentTypeEnum.PAGE))
            clauses.add(new InSpaceQuery(spaceKey))
            String titleField = SearchFieldMappings.TITLE.getName()
            if (tokens.size() > 1) {
                clauses.add(new TextFieldQuery(titleField,
                    String.join(" ", tokens.subList(0, tokens.size() - 1)), BooleanOperator.AND))
            }
            clauses.add(new WildcardTextFieldQuery(titleField,
                tokens.get(tokens.size() - 1) + "*", BooleanOperator.AND))

            searchManager.scan(
                Collections.singletonList(Index.CONTENT),
                BooleanQuery.andQuery(clauses.toArray(new SearchQuery[0])),
                requestedFields,
                new Consumer<Map<String, String[]>>() {
                    @Override
                    void accept(Map<String, String[]> document) {
                        String contentId = Cfp.firstValue(document, contentIdField)
                        if (contentId == null || contentId.trim().isEmpty()) {
                            return
                        }
                        seen[0]++
                        if (hitIds.size() < idCap) {
                            hitIds.add(contentId.trim())
                        }
                    }
                }
            )
        } catch (Exception error) {
            result.put("error", "The page search in \"" + spaceKey + "\" failed (" + PageExport.errorDetail(error) +
                "). That is a failed search, not a space without a matching page.")
            return result
        }

        List<Map<String, Object>> found = new ArrayList<Map<String, Object>>()
        for (String contentId : hitIds) {
            Page page = null
            try {
                page = pageService.getIdPageLocator(Long.parseLong(contentId)).getPage()
            } catch (Exception ignored) {
                /* One unreadable id costs one candidate, never the whole list.
                 * The search itself answered, which is the distinction that
                 * matters to the caller. */
                continue
            }
            if (page == null || !spaceKey.equalsIgnoreCase(String.valueOf(page.getSpaceKey()))) {
                continue
            }
            if (takenIds.add(page.getIdAsString())) {
                found.add(pageRow(page))
            }
        }
        found.sort { Map<String, Object> a, Map<String, Object> b ->
            return PageExport.str(a, "title", "").compareToIgnoreCase(PageExport.str(b, "title", ""))
        }

        for (Map<String, Object> row : found) {
            if (pages.size() >= limit) {
                result.put("truncated", Boolean.TRUE)
                break
            }
            pages.add(row)
        }
        if (seen[0] > hitIds.size()) {
            result.put("truncated", Boolean.TRUE)
        }

        result.put("ok", Boolean.TRUE)
        return result
    }

    private static Map<String, Object> pageRow(Page page) {
        Map<String, Object> row = new LinkedHashMap<String, Object>()
        row.put("id", page.getIdAsString())
        row.put("title", page.getTitle())
        return row
    }
}


/* =============================================================================
 * The database read path
 *
 * SQL is the route of last resort in this script and it is taken for exactly one
 * thing: the space list the export form offers. The Java API that used to answer
 * it, com.atlassian.confluence.api.service.content.SpaceService, is a Spring AOP
 * proxy whose resolution throws inside a ScriptRunner REST endpoint - the measured
 * message stands at the import block on top of this file.
 *
 * The access shape is the one the sibling space-configuration script measured on a
 * live instance: TransactionalExecutorFactory, then createReadOnly(), then
 * execute(callback). NO SAL rdbms type is named statically. The callback interface
 * is loaded by name and implemented with a JDK proxy, so this file still compiles
 * on an instance where the package is absent instead of failing to start.
 *
 * createReadOnly() is not decoration. It is the one thing that makes the read-only
 * claim of this script enforceable rather than a matter of reviewing every
 * statement by eye. The single statement is a SELECT and its single value travels
 * as a bound parameter; nothing is concatenated into SQL anywhere below.
 * ========================================================================== */

class Db {

    static final String EXECUTOR_FACTORY = "com.atlassian.sal.api.rdbms.TransactionalExecutorFactory"
    static final String CONNECTION_CALLBACK = "com.atlassian.sal.api.rdbms.ConnectionCallback"

    /* Exception class plus message, clamped. PageExport.errorDetail says the same
     * thing and is deliberately not reused: that class sits inside the block the
     * offline suite compiles and this one cannot, because it names JDBC types. */
    static String why(Throwable error) {
        if (error == null) {
            return null
        }
        String message = error.getMessage()
        String detail = error.getClass().getSimpleName()
        if (message != null && !message.trim().isEmpty()) {
            detail = detail + " - " + message.trim()
        }
        return detail.length() > 300 ? detail.substring(0, 300) + " [clamped]" : detail
    }

    /* The factory, or null with the reason in the returned map. Acquisition and
     * resolution are different questions: a type that resolves and yields no
     * component has to read differently from a type that could not be loaded, and
     * neither of them may read like a database without spaces. */
    static Map<String, Object> factory() {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("factory", null)
        out.put("failure", null)
        try {
            Object component = ComponentLocator.getComponent(Class.forName(EXECUTOR_FACTORY))
            if (component == null) {
                out.put("failure", "The SAL read-only executor factory resolved but no component was " +
                    "returned, so no statement was attempted.")
            } else {
                out.put("factory", component)
            }
        } catch (Throwable error) {
            out.put("failure", "The SAL read-only executor factory could not be obtained: " + why(error) +
                ". No statement was attempted.")
        }
        return out
    }

    /* The body handed over as an implementation of the SAL callback interface, which
     * is known only as a runtime Class and is therefore implemented with a JDK proxy.
     * Extracted so the self-check below can build one without running a statement:
     * whether a callback can be built at all is one of the four things it reports. */
    static Object callback(Class callbackType, Closure body) {
        return SalCallback.create(callbackType, body, "appFootprint-callback")
    }

    /* Runs the body against a read-only connection. The callback type is loaded by
     * name and implemented with a JDK proxy for the reason stated above, and the
     * factory is called through InvokerHelper rather than as a named method on an
     * Object: a dynamic method name would show up as an error in the ScriptRunner
     * editor, which is the one place an administrator reads this file before
     * running it. Failures are thrown, never swallowed - the caller turns them into
     * a refusal that names the reason. */
    static Object withConnection(Object executorFactory, Closure body) {
        Class callbackType = Class.forName(CONNECTION_CALLBACK)
        Object executor = InvokerHelper.invokeMethod(executorFactory, "createReadOnly", new Object[0])
        if (executor == null) {
            throw new IllegalStateException("createReadOnly() returned no executor")
        }
        return InvokerHelper.invokeMethod(executor, "execute",
            [callback(callbackType, body)] as Object[])
    }

    /* The Confluence schema is not a public API, so a column this script names can
     * disappear in an upgrade. It is read through the database catalogue BEFORE the
     * statement runs rather than by running the statement and seeing what happens: a
     * missing column has to produce a sentence naming it, not a picker that lists
     * nothing - or, if the vanished column is the one restricted on, a picker that
     * silently lists every space including the archived ones.
     *
     * Returns the missing columns, or a failure when the catalogue itself could not
     * be read. Those two are different answers and are never merged. */
    static Map<String, Object> shape(Connection connection, String table, List<String> required) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("table", table)
        out.put("missing", new ArrayList<String>())
        out.put("failure", null)
        try {
            Set<String> present = new LinkedHashSet<String>()
            DatabaseMetaData meta = connection.getMetaData()
            /* Identifier case is a property of the database, not of this file.
             * PostgreSQL folds unquoted names to lower case and other engines fold
             * to upper, so both spellings are asked for and the first that answers
             * wins. */
            for (String candidate : [table.toLowerCase(Locale.ROOT), table.toUpperCase(Locale.ROOT)]) {
                ResultSet columns = meta.getColumns(null, null, candidate, null)
                try {
                    while (columns.next()) {
                        String name = columns.getString("COLUMN_NAME")
                        if (name != null) {
                            present.add(name.toLowerCase(Locale.ROOT))
                        }
                    }
                } finally {
                    columns.close()
                }
                if (!present.isEmpty()) {
                    break
                }
            }
            List<String> missing = (List<String>) out.get("missing")
            for (String column : required) {
                if (!present.contains(column.toLowerCase(Locale.ROOT))) {
                    missing.add(column)
                }
            }
        } catch (Throwable error) {
            out.put("failure", "The database catalogue could not be read: " + why(error))
        }
        return out
    }

    /* A read that failed and a read that found nothing return different objects. A
     * fail-soft accessor answering the same way for both is exactly how a failed
     * read turns into a proven absence, so the failure travels WITH the result. */
    static Map<String, Object> query(Connection connection, String sql, List<String> arguments,
                                     List<String> columns, int cap) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        List<Map<String, String>> rows = new ArrayList<Map<String, String>>()
        out.put("rows", rows)
        out.put("truncated", Boolean.FALSE)
        out.put("failure", null)
        out.put("cap", Integer.valueOf(cap))
        PreparedStatement statement = null
        try {
            statement = connection.prepareStatement(sql)
            for (int index = 0; index < arguments.size(); index++) {
                statement.setString(index + 1, arguments.get(index))
            }
            ResultSet results = statement.executeQuery()
            try {
                while (results.next()) {
                    if (rows.size() >= cap) {
                        /* Reached only when a row exists BEYOND the cap, so a result
                         * that ends exactly at the cap is not announced as cut. A
                         * report that cannot tell those apart announces a truncation
                         * that did not happen, or hides one that did. */
                        out.put("truncated", Boolean.TRUE)
                        break
                    }
                    Map<String, String> row = new LinkedHashMap<String, String>()
                    for (String column : columns) {
                        row.put(column, results.getString(column))
                    }
                    rows.add(row)
                }
            } finally {
                results.close()
            }
        } catch (Throwable error) {
            out.put("failure", "The statement failed: " + why(error))
        } finally {
            if (statement != null) {
                try {
                    statement.close()
                } catch (Throwable ignored) {
                    /* A close that fails changes nothing about the rows already read
                     * and must not turn a successful read into a failed one. */
                }
            }
        }
        return out
    }

    /* The picker read in one place: verify the shape, run the statement, and let
     * SpaceCatalog decide between a list and a refusal. The statement is not run at
     * all when a column it names is missing - running it anyway would either fail
     * with a database error saying less than the catalogue already said or, if the
     * missing column is the one restricted on, hand back every space there is. */
    static Map<String, Object> spaceRows(Connection connection) {
        if (connection == null) {
            return SpaceCatalog.spaceList(null, null)
        }
        Map<String, Object> shape = shape(connection, SpaceCatalog.TABLE, SpaceCatalog.COLUMNS)
        if (SpaceCatalog.shapeProblem(shape) != null) {
            return SpaceCatalog.spaceList(shape, null)
        }
        Map<String, Object> found = query(connection, SpaceCatalog.SQL, [SpaceCatalog.STATUS_CURRENT],
            SpaceCatalog.READ, SpaceCatalog.CAP)
        return SpaceCatalog.spaceList(shape, found)
    }

    /* The read path asked whether it resolves, one building block at a time.
     *
     * This method reports faults, so it may not raise one: every step is guarded on
     * its own, and a step that could not be attempted says so instead of counting
     * as a pass. The wording and every decision about it live in SelfCheck, which
     * names nothing that needs an instance and is therefore under test offline.
     *
     * deep=false is what a standard report pays for: one component lookup and one
     * class load. deep=true additionally creates the executor and reads the
     * catalogue, which opens a database connection, and is reached from diag=true
     * alone. */
    static List<Map<String, Object>> probe(boolean deep) {
        List<Map<String, Object>> steps = new ArrayList<Map<String, Object>>()

        Map<String, Object> resolved = factory()
        Object executorFactory = resolved.get("factory")
        steps.add(SelfCheck.step(SelfCheck.STEP_FACTORY, executorFactory != null,
            executorFactory == null ? String.valueOf(resolved.get("failure")) : null))

        Class callbackType = null
        String callbackFailure = null
        try {
            Class loaded = Class.forName(CONNECTION_CALLBACK)
            /* Loading the interface is half the question. Whether an implementation
             * can be built for it is the other half, and it is the half the read
             * actually depends on. */
            Closure nothing = { Object connection -> return null }
            if (callback(loaded, nothing) == null) {
                callbackFailure = "The callback interface loaded but no implementation could be built for it."
            } else {
                callbackType = loaded
            }
        } catch (Throwable error) {
            callbackFailure = "The connection callback interface could not be loaded: " + why(error)
        }
        steps.add(SelfCheck.step(SelfCheck.STEP_CALLBACK, callbackType != null, callbackFailure))

        Object executor = null
        if (!deep) {
            steps.add(SelfCheck.onRequest(SelfCheck.STEP_EXECUTOR))
        } else if (executorFactory == null) {
            steps.add(SelfCheck.blocked(SelfCheck.STEP_EXECUTOR, SelfCheck.STEP_FACTORY))
        } else {
            try {
                executor = InvokerHelper.invokeMethod(executorFactory, "createReadOnly", new Object[0])
                steps.add(SelfCheck.step(SelfCheck.STEP_EXECUTOR, executor != null,
                    "createReadOnly() returned no executor."))
            } catch (Throwable error) {
                steps.add(SelfCheck.step(SelfCheck.STEP_EXECUTOR, false,
                    "The read-only executor could not be created: " + why(error)))
            }
        }

        if (!deep) {
            steps.add(SelfCheck.onRequest(SelfCheck.STEP_CATALOGUE))
        } else if (executor == null || callbackType == null) {
            steps.add(SelfCheck.blocked(SelfCheck.STEP_CATALOGUE,
                executor == null ? SelfCheck.STEP_EXECUTOR : SelfCheck.STEP_CALLBACK))
        } else {
            try {
                Closure read = { Connection connection ->
                    return shape(connection, SpaceCatalog.TABLE, SpaceCatalog.COLUMNS)
                }
                Object answer = InvokerHelper.invokeMethod(executor, "execute",
                    [callback(callbackType, read)] as Object[])
                steps.add(SelfCheck.catalogue(answer instanceof Map ? (Map<String, Object>) answer : null))
            } catch (Throwable error) {
                steps.add(SelfCheck.step(SelfCheck.STEP_CATALOGUE, false,
                    "The database catalogue could not be read: " + why(error)))
            }
        }
        return steps
    }
}


/* =============================================================================
 * Confluence page export - decision read
 * ========================================================================== */

/* Result of reading the Decision column back from an existing export page.
 * The three outcomes are kept distinguishable on purpose: a failed read must
 * never look like "this page has no decisions yet", because the caller would
 * then render an empty Decision column and overwrite every administrator note.
 * Same discipline as the usage measurement above - a failed read is never
 * reported as an empty or zero result. */
/* OP-1066. The instance-wide macro catalogue, as a second source of macro names.
 *
 * WHY THIS EXISTS. The descriptor walk records a macro only when the module
 * descriptor implements MacroMetadataSource. An app that registers one generic
 * host module and instantiates its macros at runtime out of its own storage
 * therefore contributes no name at all, and a name is exactly what the content
 * index is queried with: Analyzer.scanMacroName runs once per known macro and
 * builds a MacroUsageQuery from that string. No name means no query, and the
 * figures that come out are unasked rather than unfound.
 *
 * Measured on a customer instance against Adaptavist ScriptRunner for Confluence
 * 10.8.0: 99 enabled modules, one of them classified as a macro module, zero
 * macros enumerated, while the app's own registry export held 17 script macros.
 *
 * THE SOURCE. MacroMetadataManager.getAllMacroMetadata() is documented as
 * "Retrieve all available metadata for macros in the system", and each
 * MacroMetadata carries getMacroName() and getPluginKey(). Attribution therefore
 * needs no heuristic and nothing is guessed: a name is attributed to the app whose
 * plugin key the catalogue itself names, or to nobody.
 *
 * RESOLVED BY NAME, exactly like Db. The manager is a Spring component and can
 * reach a ScriptRunner endpoint as an AOP proxy; naming such a type statically is
 * what took the export space picker down twice (OP-1008, OP-1063). Every read is
 * guarded separately, and a failure is reported as a failure. An empty catalogue
 * and an unreachable one must never produce the same result, because the whole
 * point of this class is that a zero says whether anything was asked. */
class MacroCatalog {

    static final String MANAGER = "com.atlassian.confluence.macro.browser.MacroMetadataManager"

    /* Keys: ok (Boolean), failure (String or null), byPlugin (plugin key to the
     * list of macro names it owns), total (int, names accepted overall). byPlugin
     * is always a map, never null, so a caller cannot read a failure as an empty
     * catalogue by accident - it has to look at ok. */
    static Map<String, Object> load() {
        Map<String, List<String>> byPlugin = new LinkedHashMap<String, List<String>>()
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("ok", Boolean.FALSE)
        out.put("failure", null)
        out.put("byPlugin", byPlugin)
        out.put("total", Integer.valueOf(0))

        Object manager = null
        try {
            manager = ComponentLocator.getComponent(Class.forName(MANAGER))
        } catch (Throwable error) {
            out.put("failure", "The instance-wide macro catalogue could not be obtained: " +
                Db.why(error) + ". No macro name was taken from it.")
            return out
        }
        if (manager == null) {
            out.put("failure", "The instance-wide macro catalogue resolved but no component was " +
                "returned. No macro name was taken from it.")
            return out
        }

        Object all = null
        try {
            all = InvokerHelper.invokeMethod(manager, "getAllMacroMetadata", new Object[0])
        } catch (Throwable error) {
            out.put("failure", "The instance-wide macro catalogue was reached but did not answer: " +
                Db.why(error) + ". No macro name was taken from it.")
            return out
        }
        if (!(all instanceof Collection)) {
            out.put("failure", "The instance-wide macro catalogue answered with " +
                (all == null ? "nothing" : all.getClass().getSimpleName()) +
                " instead of a collection. No macro name was taken from it.")
            return out
        }

        /* The catalogue answered. From here a name that cannot be read is a skipped
         * name and not a failed catalogue, so ok is already true: the difference
         * that matters to every caller is whether the question was asked at all. */
        int total = 0
        int unattributed = 0
        for (Object entry : (Collection) all) {
            String macroName = readString(entry, "getMacroName")
            if (macroName == null || macroName.trim().isEmpty()) {
                continue
            }
            /* getPluginKey is read as guardedly as the name rather than trusted: it is
             * verified present on MacroMetadata in the Confluence javadoc, but this
             * file runs on whatever version the customer has, and a macro that cannot
             * be attributed has to stay unattributed instead of throwing. */
            String pluginKey = readString(entry, "getPluginKey")
            if (pluginKey == null || pluginKey.trim().isEmpty()) {
                unattributed++
                continue
            }
            List<String> names = byPlugin.get(pluginKey)
            if (names == null) {
                names = new ArrayList<String>()
                byPlugin.put(pluginKey, names)
            }
            if (!names.contains(macroName)) {
                names.add(macroName)
                total++
            }
        }

        out.put("ok", Boolean.TRUE)
        out.put("total", Integer.valueOf(total))
        if (unattributed > 0) {
            out.put("failure", String.valueOf(unattributed) + " macro name(s) in the instance-wide " +
                "catalogue name no owning app and were therefore not attributed to one.")
        }
        return out
    }

    /* One string off one catalogue entry, invoked by name for the same reason the
     * manager itself is resolved by name. A value that cannot be read costs this one
     * entry its attribution and never the walk over the rest of the catalogue. */
    private static String readString(Object entry, String getter) {
        try {
            return (String) InvokerHelper.invokeMethod(entry, getter, new Object[0])
        } catch (Throwable ignored) {
            return null
        }
    }
}

