
class ImpactDimension {
    String key
    String label
    long numerator
    Long denominator
    boolean partial

    ImpactDimension(String key, String label, long numerator, Long denominator, boolean partial) {
        this.key = key
        this.label = label
        this.numerator = numerator
        this.denominator = denominator
        this.partial = partial
    }

    boolean available() {
        return denominator != null && denominator.longValue() > 0L
    }

    BigDecimal percent() {
        if (!available() || numerator <= 0L) {
            return BigDecimal.ZERO.setScale(6)
        }
        BigDecimal value = BigDecimal.valueOf(numerator)
            .multiply(BigDecimal.valueOf(100L))
            .divide(BigDecimal.valueOf(denominator.longValue()), 6, java.math.RoundingMode.HALF_UP)
        BigDecimal ceiling = BigDecimal.valueOf(100L).setScale(6)
        return value.compareTo(ceiling) > 0 ? ceiling : value
    }

    String reason() {
        StringBuilder out = new StringBuilder()
        out.append(label).append(": ").append(numerator).append(" of ")
            .append(denominator).append(" (")
            .append(percent().setScale(2, java.math.RoundingMode.HALF_UP)).append("%).")
        if (partial) {
            out.append(" This is a lower bound.")
        }
        return out.toString()
    }

    Map<String, Object> asMap() {
        return [
            key: key,
            label: label,
            numerator: numerator,
            denominator: denominator,
            available: available(),
            percent: available() ? percent() : null,
            partial: partial
        ] as LinkedHashMap
    }
}
