
class ImpactAssessment {
    String level
    String label
    int rank
    boolean partial
    BigDecimal maxPercent = BigDecimal.ZERO.setScale(6)
    List<String> reasons = new ArrayList<String>()
    List<ImpactDimension> dimensions = new ArrayList<ImpactDimension>()

    void applyRank(int selectedRank) {
        rank = selectedRank
        if (selectedRank == 7) {
            level = "CRITICAL"
            label = "Critical"
        } else if (selectedRank == 6) {
            level = "HIGH"
            label = "High"
        } else if (selectedRank == 5) {
            level = "MEDIUM"
            label = "Medium"
        } else {
            level = "LOW"
            label = "Low"
        }
    }

    Map<String, Object> asMap() {
        List<Map<String, Object>> dimensionMaps = new ArrayList<Map<String, Object>>()
        for (Iterator<ImpactDimension> dimensionIterator = dimensions.iterator(); dimensionIterator.hasNext(); ) {
            ImpactDimension dimension = dimensionIterator.next()
            if (dimension != null) {
                dimensionMaps.add(dimension.asMap())
            }
        }
        return [
            level: level,
            label: label,
            rank: rank,
            partial: partial,
            maxPercent: maxPercent,
            reasons: reasons,
            dimensions: dimensionMaps
        ] as LinkedHashMap
    }
}
