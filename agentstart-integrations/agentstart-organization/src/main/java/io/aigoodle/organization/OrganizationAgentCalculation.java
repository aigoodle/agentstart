package io.aigoodle.organization;

import static io.aigoodle.organization.OrganizationSupport.bad;
import static io.aigoodle.organization.OrganizationSupport.blank;

import java.math.BigDecimal;

/**
 * Exact arithmetic for automatic completion. The ordinary calculator uses double, which is fine for
 * a draft but cannot certify that a submitted result did not round or lose a significant digit.
 */
final class OrganizationAgentCalculation {
    private final String expression;
    private int index;

    private OrganizationAgentCalculation(String expression) {
        this.expression = expression;
    }

    static String verify(String text) {
        if (blank(text) || text.length() > 128 || !text.matches("[0-9 +*/().-]+")) throw bad("只支持简单四则运算");
        try {
            var parser = new OrganizationAgentCalculation(text);
            var value = parser.sum().stripTrailingZeros();
            parser.spaces();
            if (parser.index != text.length() || value.precision() > 32 || value.scale() > 32)
                throw bad("表达式无效或结果超过自动校验范围");
            return value.toPlainString();
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw bad("运算无效或除法需要人工确认精度");
        }
    }

    private BigDecimal sum() {
        var value = product();
        while (true) {
            if (take('+')) value = value.add(product());
            else if (take('-')) value = value.subtract(product());
            else return value;
        }
    }

    private BigDecimal product() {
        var value = term();
        while (true) {
            if (take('*')) value = value.multiply(term());
            else if (take('/')) value = value.divide(term());
            else return value;
        }
    }

    private BigDecimal term() {
        if (take('+')) return term();
        if (take('-')) return term().negate();
        if (take('(')) {
            var nested = sum();
            if (!take(')')) throw bad("运算表达式缺少右括号");
            return nested;
        }
        int start = index;
        while (index < expression.length()) {
            char c = expression.charAt(index);
            if (!Character.isDigit(c) && c != '.') break;
            index++;
        }
        return new BigDecimal(expression.substring(start, index));
    }

    private boolean take(char c) {
        spaces();
        if (index >= expression.length() || expression.charAt(index) != c) return false;
        index++;
        return true;
    }

    private void spaces() {
        while (index < expression.length() && expression.charAt(index) == ' ') index++;
    }
}
