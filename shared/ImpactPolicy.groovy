
class ImpactPolicy {
    static final BigDecimal CRITICAL_PERCENT = new BigDecimal("50")
    static final BigDecimal HIGH_PERCENT = new BigDecimal("20")
    static final BigDecimal MEDIUM_PERCENT = new BigDecimal("5")

    static boolean isDecommissionCandidate(Boolean systemProvided, ImpactAssessment assessment) {
        return Boolean.FALSE.equals(systemProvided) && assessment != null &&
            "NO_DETECTABLE_FOOTPRINT".equals(assessment.level)
    }

    static int rankFor(ImpactDimension dimension) {
        if (dimension == null || !dimension.available() || dimension.numerator <= 0L) {
            return 0
        }
        BigDecimal scaledNumerator = BigDecimal.valueOf(dimension.numerator)
            .multiply(BigDecimal.valueOf(100L))
        BigDecimal denominator = BigDecimal.valueOf(dimension.denominator.longValue())
        if (scaledNumerator.compareTo(denominator.multiply(CRITICAL_PERCENT)) >= 0) {
            return 7
        }
        if (scaledNumerator.compareTo(denominator.multiply(HIGH_PERCENT)) >= 0) {
            return 6
        }
        if (scaledNumerator.compareTo(denominator.multiply(MEDIUM_PERCENT)) >= 0) {
            return 5
        }
        return 4
    }

    static ImpactAssessment assess(List<ImpactDimension> dimensions, boolean incomplete) {
        List<ImpactDimension> safe = dimensions == null ?
            Collections.<ImpactDimension>emptyList() : dimensions
        ImpactAssessment result = new ImpactAssessment()
        result.dimensions.addAll(safe)

        int selectedRank = 0
        boolean unavailablePositive = false
        for (ImpactDimension dimension : safe) {
            if (dimension == null) {
                continue
            }
            if (!dimension.available() && dimension.numerator > 0L) {
                unavailablePositive = true
            }
            int rank = rankFor(dimension)
            if (rank > selectedRank) {
                selectedRank = rank
            }
            BigDecimal dimensionPercent = dimension.percent()
            if (dimension.available() && dimensionPercent.compareTo(result.maxPercent) > 0) {
                result.maxPercent = dimensionPercent
            }
            result.partial = result.partial || dimension.partial
        }

        result.partial = result.partial || incomplete || unavailablePositive
        if (selectedRank > 0) {
            result.applyRank(selectedRank)
            for (ImpactDimension dimension : safe) {
                if (rankFor(dimension) == selectedRank) {
                    result.reasons.add(dimension.reason())
                }
            }
            return result
        }
        if (result.partial) {
            result.level = "REVIEW_REQUIRED"
            result.label = "Review required"
            result.rank = 2
            result.reasons.add("The measurable footprint is incomplete; zero impact is not established.")
            return result
        }
        result.level = "NO_DETECTABLE_FOOTPRINT"
        result.label = "No detectable footprint"
        result.rank = 0
        result.reasons.add("Every available instance-relative usage dimension is zero.")
        return result
    }
}
