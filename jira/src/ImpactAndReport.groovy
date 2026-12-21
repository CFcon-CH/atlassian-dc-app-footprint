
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

    List<AppModuleInfo> modules = new ArrayList<AppModuleInfo>()
    List<CustomFieldFootprint> customFields = new ArrayList<CustomFieldFootprint>()
    List<WorkflowReference> workflowReferences = new ArrayList<WorkflowReference>()
    List<WorkflowExtension> workflowExtensions = new ArrayList<WorkflowExtension>()

    /* workflow modules this app registers, whether or not any is configured or enabled */
    List<String> workflowModuleKeys = new ArrayList<String>()
    List<WorkflowModuleRead> workflowModuleReads = new ArrayList<WorkflowModuleRead>()
    boolean workflowModuleListUnread
    boolean hiddenByFilter
    int openWorkflowPositions
    boolean workflowWalkIncomplete
    List<String> diagnostics = new ArrayList<String>()

    /* aggregates, computed exactly once by finish() */
    int enabledModuleCount
    Map<String, Integer> categoryCounts = new TreeMap<String, Integer>()
    Map<String, Integer> moduleTypeCounts = new LinkedHashMap<String, Integer>()
    long issueFieldAssociations
    boolean issueFieldAssociationsPartial
    long activeIssueFieldAssociations
    long archivedIssueFieldAssociations
    boolean issueAssociationSplitPartial
    int screenPlacements
    int uniqueScreens
    int workflowCount
    int activeWorkflowCount
    int activeProjectWorkflowCount
    int archivedProjectWorkflowCount
    boolean workflowReachPartitionPartial
    int workflowReferenceCount

    /* extension points this app contributes to workflows */
    int extensionPointCount
    int postFunctionCount
    int conditionCount
    int validatorCount
    int preFunctionCount
    int extensionWorkflowCount
    int extensionTransitionCount
    int orderingRiskCount
    int orderingUnknownCount
    int workflowModulesEnabled
    int workflowModulesDisabled
    int workflowModulesUnknown
    String workflowCapability = Fp.CAPABILITY_NONE

    int footprintSignals
    boolean detected
    int diagnosticCount

    /* HTTP surface, counted from the descriptors */
    int restModules
    int servletModules

    /* Blast radius across both paths, deduplicated by project */
    List<String> impactedProjectKeys = new ArrayList<String>()
    Long impactedIssues
    String impactState = Fp.NOT_EVALUATED
    boolean impactPartial
    List<String> activeImpactedProjectKeys = new ArrayList<String>()
    List<String> archivedImpactedProjectKeys = new ArrayList<String>()
    List<String> unknownImpactedProjectKeys = new ArrayList<String>()
    Long activeImpactedIssues
    Long archivedImpactedIssues
    boolean activeImpactPartial
    boolean archivedImpactPartial

    /*
     * A disabled module is an observation and stays out of diagnostics, whose every entry
     * counts as a read error. An enabled module without a class is not expected and did
     * not throw either: it goes in with its own code, so it degrades the report visibly
     * and is still told apart from a read that failed. The enablement failure itself was
     * noted when it happened.
     */
    void recordWorkflowModule(WorkflowModuleRead read) {
        if (read.moduleKey == null || read.moduleKey.isEmpty() ||
            workflowModuleKeys.contains(read.moduleKey)) {
            return
        }
        workflowModuleKeys.add(read.moduleKey)
        workflowModuleReads.add(read)
        if (read.failure != null) {
            diagnostics.add(Fp.MODULE_IMPLEMENTATION_READ_FAILED + " " + read.completeKey + " -> " + read.failure)
        } else if (read.competesForClass()) {
            diagnostics.add(read.codes().last() + " " + read.completeKey + " -> the class getter returned null")
        }
    }

    List<Map<String, Object>> workflowModuleDiagnostics() {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>()
        for (Iterator<WorkflowModuleRead> readIterator = workflowModuleReads.iterator(); readIterator.hasNext(); ) {
            WorkflowModuleRead read = readIterator.next()
            for (Iterator<String> codeIterator = read.codes().iterator(); codeIterator.hasNext(); ) {
                String code = codeIterator.next()
                List<String> issue = Fp.MODULE_ISSUES.get(code)
                rows.add([app: pluginKey, appName: displayName, hidden: hiddenByFilter, module: read.completeKey,
                          state: Fp.moduleStateLabel(read.enabled), code: code, kind: issue.get(0),
                          reason: issue.get(1) + (code == Fp.MODULE_IMPLEMENTATION_READ_FAILED ?
                              " " + read.failure : "")] as LinkedHashMap)
            }
        }
        return rows
    }

    void finish() {
        finish(null, null)
    }

    void finish(Map<String, Long> issuesByProject) {
        finish(issuesByProject, null)
    }

    void finish(Map<String, Long> activeIssuesByProject,
                Map<String, Long> archivedIssuesByProject) {
        enabledModuleCount = 0
        restModules = 0
        servletModules = 0
        Map<String, Integer> byType = new HashMap<String, Integer>()
        for (Iterator<AppModuleInfo> moduleIterator = modules.iterator(); moduleIterator.hasNext(); ) {
            AppModuleInfo module = moduleIterator.next()
            if (module.enabled != Boolean.TRUE) {
                continue
            }
            enabledModuleCount++
            String marker = module.descriptorName == null ?
                "" : module.descriptorName.toLowerCase(Locale.ROOT)
            for (Iterator<String> restIterator = Fp.REST_MARKERS.iterator(); restIterator.hasNext(); ) {
                String rest = restIterator.next()
                if (marker.contains(rest)) {
                    restModules++
                    break
                }
            }
            for (Iterator<String> servletIterator = Fp.SERVLET_MARKERS.iterator(); servletIterator.hasNext(); ) {
                String servlet = servletIterator.next()
                if (marker.contains(servlet)) {
                    servletModules++
                    break
                }
            }
            Integer current = categoryCounts.get(module.category)
            categoryCounts.put(module.category, current == null ? 1 : current + 1)
            Integer typeCount = byType.get(module.descriptorName)
            byType.put(module.descriptorName, typeCount == null ? 1 : typeCount + 1)
        }

        List<Map.Entry<String, Integer>> entries =
            new ArrayList<Map.Entry<String, Integer>>(byType.entrySet())
        entries.sort { Map.Entry<String, Integer> a, Map.Entry<String, Integer> b ->
            int byCount = Integer.compare(b.value, a.value)
            if (byCount != 0) {
                return byCount
            }
            String left = a.key == null ? "" : a.key
            String right = b.key == null ? "" : b.key
            return left.compareToIgnoreCase(right)
        }
        moduleTypeCounts = new LinkedHashMap<String, Integer>()
        for (Iterator<Map.Entry<String, Integer>> entryIterator = entries.iterator(); entryIterator.hasNext(); ) {
            Map.Entry<String, Integer> entry = entryIterator.next()
            moduleTypeCounts.put(entry.key, entry.value)
        }

        issueFieldAssociations = 0L
        issueFieldAssociationsPartial = false
        activeIssueFieldAssociations = 0L
        archivedIssueFieldAssociations = 0L
        issueAssociationSplitPartial = false
        screenPlacements = 0
        Set<Long> screenIds = new HashSet<Long>()
        diagnosticCount = diagnostics.size()
        for (Iterator<CustomFieldFootprint> fieldIterator = customFields.iterator(); fieldIterator.hasNext(); ) {
            CustomFieldFootprint field = fieldIterator.next()
            if (field.issuesWithValueState == Fp.MEASURED && field.issuesWithValue != null) {
                issueFieldAssociations += field.issuesWithValue.longValue()
            } else {
                issueFieldAssociationsPartial = true
            }
            if (field.issueSplitState == Fp.MEASURED &&
                field.activeIssuesWithValue != null && field.archivedIssuesWithValue != null) {
                activeIssueFieldAssociations += field.activeIssuesWithValue.longValue()
                archivedIssueFieldAssociations += field.archivedIssuesWithValue.longValue()
            } else if (field.issuesWithValueState != Fp.DISABLED) {
                issueAssociationSplitPartial = true
            }
            screenPlacements += field.screenPlacements.size()
            for (Iterator<ScreenPlacementInfo> placementIterator = field.screenPlacements.iterator();
                 placementIterator.hasNext(); ) {
                ScreenPlacementInfo placement = placementIterator.next()
                if (placement.screenId != null) {
                    screenIds.add(placement.screenId)
                }
            }
            diagnosticCount += field.diagnostics.size()
        }
        uniqueScreens = screenIds.size()

        workflowCount = workflowReferences.size()
        activeWorkflowCount = 0
        activeProjectWorkflowCount = 0
        archivedProjectWorkflowCount = 0
        workflowReachPartitionPartial = false
        workflowReferenceCount = 0
        for (Iterator<WorkflowReference> referenceIterator = workflowReferences.iterator();
             referenceIterator.hasNext(); ) {
            WorkflowReference reference = referenceIterator.next()
            if (reference.active == Boolean.TRUE) {
                activeWorkflowCount++
            }
            if (!reference.activeProjectKeys.isEmpty()) {
                activeProjectWorkflowCount++
            }
            if (!reference.archivedProjectKeys.isEmpty()) {
                archivedProjectWorkflowCount++
            }
            if (reference.reachPartitionState == Fp.MEASURED) {
                if (!reference.unknownProjectKeys.isEmpty()) {
                    workflowReachPartitionPartial = true
                }
            } else if (reference.reachPartitionState != Fp.DISABLED &&
                       reference.reachState != Fp.NOT_EVALUATED) {
                workflowReachPartitionPartial = true
            }
            workflowReferenceCount += reference.references
        }

        extensionPointCount = workflowExtensions.size()
        postFunctionCount = 0
        conditionCount = 0
        validatorCount = 0
        preFunctionCount = 0
        orderingRiskCount = 0
        orderingUnknownCount = 0
        Set<String> extensionWorkflows = new TreeSet<String>()
        Set<String> extensionTransitions = new TreeSet<String>()
        for (Iterator<WorkflowExtension> extensionIterator = workflowExtensions.iterator();
             extensionIterator.hasNext(); ) {
            WorkflowExtension extension = extensionIterator.next()
            if (Fp.KIND_POST_FUNCTION == extension.kind) {
                postFunctionCount++
            } else if (Fp.KIND_CONDITION == extension.kind) {
                conditionCount++
            } else if (Fp.KIND_VALIDATOR == extension.kind) {
                validatorCount++
            } else if (Fp.KIND_PRE_FUNCTION == extension.kind) {
                preFunctionCount++
            }
            if (extension.orderingRisk) {
                orderingRiskCount++
            }
            if (Fp.ORDERING_UNKNOWN == extension.orderingStatus) {
                orderingUnknownCount++
            }
            if (extension.workflowName != null) {
                extensionWorkflows.add(extension.workflowName)
                extensionTransitions.add(extension.workflowName + " " +
                    extension.scope + " " + extension.transitionId)
            }
        }
        extensionWorkflowCount = extensionWorkflows.size()
        extensionTransitionCount = extensionTransitions.size()
        workflowModulesEnabled = 0
        workflowModulesDisabled = 0
        workflowModulesUnknown = 0
        for (Iterator<WorkflowModuleRead> readIterator = workflowModuleReads.iterator(); readIterator.hasNext(); ) {
            WorkflowModuleRead read = readIterator.next()
            if (read.enabled == null) {
                workflowModulesUnknown++
            } else if (read.enabled) {
                workflowModulesEnabled++
            } else {
                workflowModulesDisabled++
            }
        }
        workflowCapability = Fp.workflowCapability(workflowModulesEnabled, workflowModulesDisabled,
            workflowModulesUnknown, workflowModuleListUnread,
            openWorkflowPositions > 0 || workflowWalkIncomplete, extensionPointCount)

        /*
         * An extension point counts as detection: the structural walk finds one
         * even where asXML() failed and the token scan had nothing to read.
         *
         * footprintSignals deliberately stays as it was. Extension points and
         * workflow references describe the same underlying facts from two
         * angles, and adding them here would move every impact score without
         * anything in the instance having changed.
         */
        detected = !customFields.isEmpty() || !workflowReferences.isEmpty() ||
            !workflowExtensions.isEmpty()
        footprintSignals = customFields.size() + workflowReferences.size() + screenPlacements

        /*
         * Blast radius. Both paths - workflows and screens - end at projects, so the
         * union is taken before any issue is counted. Counting per workflow and per
         * field and adding up would count the same project several times.
         */
        Set<String> impacted = new TreeSet<String>()
        Set<String> activeImpacted = new TreeSet<String>()
        Set<String> archivedImpacted = new TreeSet<String>()
        Set<String> unknownImpacted = new TreeSet<String>()
        boolean anyMeasured = false
        impactPartial = false
        activeImpactPartial = false
        archivedImpactPartial = false

        for (Iterator<WorkflowReference> referenceIterator = workflowReferences.iterator();
             referenceIterator.hasNext(); ) {
            WorkflowReference reference = referenceIterator.next()
            if (reference.reachState == Fp.MEASURED) {
                anyMeasured = true
                impacted.addAll(reference.projectKeys)
                if (reference.reachPartitionState == Fp.MEASURED) {
                    activeImpacted.addAll(reference.activeProjectKeys)
                    archivedImpacted.addAll(reference.archivedProjectKeys)
                    unknownImpacted.addAll(reference.unknownProjectKeys)
                    if (!reference.unknownProjectKeys.isEmpty()) {
                        activeImpactPartial = true
                        archivedImpactPartial = true
                    }
                } else if (reference.reachPartitionState == Fp.NOT_EVALUATED) {
                    activeImpacted.addAll(reference.projectKeys)
                } else if (reference.reachPartitionState == Fp.DISABLED) {
                    activeImpacted.addAll(reference.activeProjectKeys)
                    unknownImpacted.addAll(reference.unknownProjectKeys)
                    archivedImpactPartial = true
                } else {
                    activeImpacted.addAll(reference.activeProjectKeys)
                    archivedImpacted.addAll(reference.archivedProjectKeys)
                    unknownImpacted.addAll(reference.unknownProjectKeys)
                    activeImpactPartial = true
                    archivedImpactPartial = true
                }
            } else if (reference.reachState != Fp.NOT_EVALUATED) {
                activeImpactPartial = true
                archivedImpactPartial = true
            }
        }
        for (Iterator<CustomFieldFootprint> fieldIterator = customFields.iterator(); fieldIterator.hasNext(); ) {
            CustomFieldFootprint field = fieldIterator.next()
            if (field.reachState == Fp.MEASURED) {
                anyMeasured = true
                impacted.addAll(field.reachProjectKeys)
                if (field.reachPartitionState == Fp.MEASURED) {
                    activeImpacted.addAll(field.activeReachProjectKeys)
                    archivedImpacted.addAll(field.archivedReachProjectKeys)
                    unknownImpacted.addAll(field.unknownReachProjectKeys)
                    if (!field.unknownReachProjectKeys.isEmpty()) {
                        activeImpactPartial = true
                        archivedImpactPartial = true
                    }
                } else if (field.reachPartitionState == Fp.NOT_EVALUATED) {
                    activeImpacted.addAll(field.reachProjectKeys)
                } else if (field.reachPartitionState == Fp.DISABLED) {
                    activeImpacted.addAll(field.activeReachProjectKeys)
                    unknownImpacted.addAll(field.unknownReachProjectKeys)
                    archivedImpactPartial = true
                } else {
                    activeImpacted.addAll(field.activeReachProjectKeys)
                    archivedImpacted.addAll(field.archivedReachProjectKeys)
                    unknownImpacted.addAll(field.unknownReachProjectKeys)
                    activeImpactPartial = true
                    archivedImpactPartial = true
                }
            } else if (field.reachState != Fp.NOT_EVALUATED) {
                activeImpactPartial = true
                archivedImpactPartial = true
            }
        }

        impacted.addAll(activeImpacted)
        impacted.addAll(archivedImpacted)
        impacted.addAll(unknownImpacted)
        impactedProjectKeys = new ArrayList<String>(impacted)
        activeImpactedProjectKeys = new ArrayList<String>(activeImpacted)
        archivedImpactedProjectKeys = new ArrayList<String>(archivedImpacted)
        unknownImpactedProjectKeys = new ArrayList<String>(unknownImpacted)
        impactedIssues = null
        activeImpactedIssues = null
        archivedImpactedIssues = null

        if (!anyMeasured && !activeImpactPartial && !archivedImpactPartial) {
            impactState = Fp.NOT_EVALUATED
        } else {
            impactState = Fp.MEASURED
            if (activeIssuesByProject != null) {
                long activeTotal = 0L
                for (Iterator<String> keyIterator = activeImpacted.iterator(); keyIterator.hasNext(); ) {
                    String key = keyIterator.next()
                    Long count = activeIssuesByProject.get(key)
                    if (count == null) {
                        activeImpactPartial = true
                    } else {
                        activeTotal += count.longValue()
                    }
                }
                activeImpactedIssues = Long.valueOf(activeTotal)
            }
            if (archivedIssuesByProject != null) {
                long archivedTotal = 0L
                for (Iterator<String> keyIterator = archivedImpacted.iterator(); keyIterator.hasNext(); ) {
                    String key = keyIterator.next()
                    Long count = archivedIssuesByProject.get(key)
                    if (count == null) {
                        archivedImpactPartial = true
                    } else {
                        archivedTotal += count.longValue()
                    }
                }
                archivedImpactedIssues = Long.valueOf(archivedTotal)
            }
            if (activeImpactedIssues != null &&
                (archivedImpacted.isEmpty() || archivedImpactedIssues != null)) {
                long combined = activeImpactedIssues.longValue()
                if (archivedImpactedIssues != null) {
                    combined += archivedImpactedIssues.longValue()
                }
                impactedIssues = Long.valueOf(combined)
            }
        }
        impactPartial = activeImpactPartial || archivedImpactPartial
    }

    boolean hasArchivedEvidence() {
        return archivedIssueFieldAssociations > 0L ||
            !archivedImpactedProjectKeys.isEmpty() ||
            (archivedImpactedIssues != null && archivedImpactedIssues.longValue() > 0L) ||
            archivedProjectWorkflowCount > 0
    }

    Map<String, Object> asMap(boolean includeModules) {
        return asMap(includeModules, null, true, true)
    }

    Map<String, Object> asMap(boolean includeModules, ImpactAssessment assessment) {
        return asMap(includeModules, assessment, true, true)
    }

    Map<String, Object> asMap(
        boolean includeModules,
        ImpactAssessment assessment,
        boolean issueCounts,
        boolean includeArchived
    ) {
        List<Map<String, Object>> fieldMaps = new ArrayList<Map<String, Object>>()
        for (Iterator<CustomFieldFootprint> fieldIterator = customFields.iterator(); fieldIterator.hasNext(); ) {
            CustomFieldFootprint field = fieldIterator.next()
            fieldMaps.add(field.asMap())
        }
        List<Map<String, Object>> workflowMaps = new ArrayList<Map<String, Object>>()
        for (Iterator<WorkflowReference> referenceIterator = workflowReferences.iterator();
             referenceIterator.hasNext(); ) {
            WorkflowReference reference = referenceIterator.next()
            workflowMaps.add(reference.asMap())
        }

        List<Map<String, Object>> extensionMaps = new ArrayList<Map<String, Object>>()
        for (Iterator<WorkflowExtension> extensionIterator = workflowExtensions.iterator();
             extensionIterator.hasNext(); ) {
            WorkflowExtension extension = extensionIterator.next()
            extensionMaps.add(extension.asMap())
        }

        Map<String, Object> impactMap = assessment == null ?
            new LinkedHashMap<String, Object>() : assessment.asMap()
        impactMap.put("state", impactState)
        impactMap.put("reachPartial", Boolean.valueOf(impactPartial))
        impactMap.put("projectCount", Integer.valueOf(impactedProjectKeys.size()))
        impactMap.put("projectKeys", impactedProjectKeys)
        impactMap.put("issues", impactedIssues)
        impactMap.put("active", [
            projectCount: activeImpactedProjectKeys.size(),
            projectKeys: activeImpactedProjectKeys,
            issues: activeImpactedIssues,
            partial: activeImpactPartial
        ] as LinkedHashMap)
        impactMap.put("archived", [
            projectCount: archivedImpactedProjectKeys.size(),
            projectKeys: archivedImpactedProjectKeys,
            issues: archivedImpactedIssues,
            partial: archivedImpactPartial
        ] as LinkedHashMap)
        impactMap.put("unknownProjectKeys", unknownImpactedProjectKeys)

        String associationState = PageExport.associationState(this, issueCounts)
        String splitState = PageExport.associationSplitState(
            this, issueCounts, includeArchived)

        Map<String, Object> result = [
            displayName: displayName,
            descriptorName: descriptorName,
            i18nNameKey: i18nNameKey,
            pluginKey: pluginKey,
            version: version,
            vendor: vendor,
            vendorUrl: vendorUrl,
            systemProvided: systemProvided,
            enabled: enabled,
            state: state,
            capabilities: [
                moduleCount: modules.size(),
                enabledModuleCount: enabledModuleCount,
                restModules: restModules,
                servletModules: servletModules,
                categories: categoryCounts,
                moduleTypes: moduleTypeCounts
            ] as LinkedHashMap,
            impact: impactMap,
            footprint: [
                detected: detected,
                customFieldCount: customFields.size(),
                issueFieldAssociations: Fp.measuredValue(
                    associationState, Long.valueOf(issueFieldAssociations)),
                issueFieldAssociationsState: associationState,
                issueFieldAssociationsPartial: issueFieldAssociationsPartial,
                activeIssueFieldAssociations: Fp.measuredValue(
                    splitState, Long.valueOf(activeIssueFieldAssociations)),
                archivedIssueFieldAssociations: Fp.measuredValue(
                    splitState, Long.valueOf(archivedIssueFieldAssociations)),
                issueAssociationSplitState: splitState,
                issueAssociationSplitPartial: issueAssociationSplitPartial,
                screenPlacements: screenPlacements,
                uniqueScreens: uniqueScreens,
                workflowCount: workflowCount,
                activeWorkflowCount: activeWorkflowCount,
                activeProjectWorkflowCount: activeProjectWorkflowCount,
                archivedProjectWorkflowCount: archivedProjectWorkflowCount,
                workflowReachPartitionPartial: workflowReachPartitionPartial,
                workflowReferences: workflowReferenceCount,
                workflowCapability: workflowCapability,
                workflowModules: workflowModuleKeys.size(),
                workflowModuleKeys: workflowModuleKeys,
                workflowModulesEnabled: workflowModulesEnabled,
                workflowModulesDisabled: workflowModulesDisabled,
                workflowModulesUnknown: workflowModulesUnknown,
                workflowModuleListUnread: workflowModuleListUnread,
                workflowModuleDiagnostics: workflowModuleDiagnostics(),
                openWorkflowPositions: openWorkflowPositions,
                extensionPoints: extensionPointCount,
                postFunctions: postFunctionCount,
                conditions: conditionCount,
                validators: validatorCount,
                preFunctions: preFunctionCount,
                extensionWorkflows: extensionWorkflowCount,
                extensionTransitions: extensionTransitionCount,
                orderingRisks: orderingRiskCount,
                orderingUnknown: orderingUnknownCount,
                customFields: fieldMaps,
                workflows: workflowMaps,
                workflowExtensions: extensionMaps
            ] as LinkedHashMap,
            diagnostics: diagnostics
        ] as LinkedHashMap

        if (includeModules) {
            List<Map<String, Object>> moduleMaps = new ArrayList<Map<String, Object>>()
            for (Iterator<AppModuleInfo> moduleIterator = modules.iterator(); moduleIterator.hasNext(); ) {
                AppModuleInfo module = moduleIterator.next()
                moduleMaps.add(module.asMap())
            }
            result.put("modules", moduleMaps)
        }
        return result
    }
}

class ImpactAnalyzer {

    static ImpactAssessment special(String level, String label, int rank, String reason) {
        ImpactAssessment result = new ImpactAssessment()
        result.level = level
        result.label = label
        result.rank = rank
        result.reasons.add(reason)
        return result
    }

    static ImpactAssessment assessJira(
        AppFootprint app,
        boolean issueCounts,
        boolean includeReach,
        boolean archivedEvidenceRequested,
        Long totalActiveIssues,
        Long totalActiveProjects,
        Long totalCustomFields,
        Long totalActiveProjectWorkflows,
        boolean inventoryIncomplete
    ) {
        List<ImpactDimension> dimensions = new ArrayList<ImpactDimension>()
        boolean incomplete = inventoryIncomplete

        if (issueCounts) {
            dimensions.add(new ImpactDimension(
                "issueFieldAssociations", "Issue-field association density",
                app.activeIssueFieldAssociations, totalActiveIssues,
                app.issueAssociationSplitPartial))
            incomplete = incomplete || app.issueAssociationSplitPartial
        }

        if (includeReach) {
            dimensions.add(new ImpactDimension(
                "impactedProjects", "Project reach",
                app.activeImpactedProjectKeys.size(), totalActiveProjects,
                app.activeImpactPartial))
            incomplete = incomplete || app.activeImpactPartial

            if (issueCounts) {
                long impactedIssueCount = app.activeImpactedIssues == null ?
                    0L : app.activeImpactedIssues.longValue()
                dimensions.add(new ImpactDimension(
                    "impactedIssues", "Issue reach",
                    impactedIssueCount, totalActiveIssues, app.activeImpactPartial))
            }
            dimensions.add(new ImpactDimension(
                "activeWorkflows", "Active Project workflow reach",
                app.activeProjectWorkflowCount, totalActiveProjectWorkflows,
                app.workflowReachPartitionPartial))
            incomplete = incomplete || app.workflowReachPartitionPartial
        } else if (!app.workflowReferences.isEmpty()) {
            incomplete = true
        }

        dimensions.add(new ImpactDimension(
            "customFields", "Custom field share",
            app.customFields.size(), totalCustomFields, false))

        ImpactAssessment current = ImpactPolicy.assess(dimensions, incomplete)
        boolean archivedIncomplete = !archivedEvidenceRequested ||
            (issueCounts && app.issueAssociationSplitPartial) ||
            (includeReach && (app.archivedImpactPartial || app.workflowReachPartitionPartial)) ||
            (!includeReach && !app.workflowReferences.isEmpty())

        if (current.rank >= 4 || current.level == "REVIEW_REQUIRED") {
            current.partial = current.partial || archivedIncomplete
            return current
        }
        if (app.hasArchivedEvidence()) {
            return special("LEGACY_ONLY", "Legacy only", 3,
                "Archived Project or Issue evidence exists, but no current footprint was detected.")
        }
        if (archivedIncomplete) {
            ImpactAssessment review = special("REVIEW_REQUIRED", "Review required", 2,
                "Archived evidence was not completely measured; a zero footprint is not established.")
            review.partial = true
            return review
        }
        current.reasons.clear()
        current.reasons.add("Every complete current and archived footprint dimension is zero.")
        return current
    }
}

/* =============================================================================
 * Confluence page export - decision read
 * ========================================================================== */

/* Result of reading the Decision column back from an existing export page.
 * The three outcomes are kept distinguishable on purpose: a failed read must
 * never look like "this page has no decisions yet", because the caller would
 * then render an empty Decision column and overwrite every administrator note.
 * Same discipline as every measurement in this report - a failed read is never
 * reported as an empty or zero result. */
