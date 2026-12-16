package com.skydive.mini;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small local math solver for simple spoken or typed arithmetic. Works with no key and no network. */
public class MathEval {

    private static final Pattern OPEN_CALC = Pattern.compile(
            "^(?:open|launch|start)\\s+(?:the\\s+)?(?:calculator|calc)(?:\\s+app)?(?:\\s+(?:and|then)\\s+|\\s*[,;]\\s*)(.+)$");
    private static final Pattern ONLY_CALC = Pattern.compile(
            "^(?:open|launch|start)\\s+(?:the\\s+)?(?:calculator|calc)(?:\\s+app)?$");
    private static final Pattern CALC_TAIL = Pattern.compile(
            "\\s+(?:in|on|with|using)\\s+(?:the\\s+)?(?:calculator|calc)(?:\\s+app)?$");
    private static final Pattern WAKE = Pattern.compile(
            "^(?:hey|ok|okay|yo)\\s+(?:skydive|sky dive|dive|assistant)[,\\s]+");
    private static final Pattern POLITE = Pattern.compile(
            "^(?:please\\s+|(?:(?:can|could|will|would)\\s+you\\s+(?:please\\s+)?))");
    private static final Pattern LEAD = Pattern.compile(
            "^(?:"
                    + "(?:do\\s+)?(?:some\\s+)?(?:quick\\s+)?(?:math(?:ematics)?|maths|arithmetic|calculation|multiplication|addition|subtraction|division)\\b\\s*"
                    + "|do\\b[\\s:,-]*|calculate\\b|compute\\b|solve\\b|work\\s+out\\b|tell\\s+me\\b|find\\b"
                    + "|what\\s*(?:'s|is|s)\\b|whats\\b|how\\s+much\\s+is\\b"
                    + ")[\\s:,-]*");
    private static final Pattern PERCENT_OF = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*(?:%|percent)\\s*of\\s*(\\d+(?:\\.\\d+)?)");
    private static final Pattern SQRT = Pattern.compile(
            "^(?:the\\s+)?(?:square\\s+root|sqrt)\\s+of\\s+(\\d+(?:\\.\\d+)?)$");
    private static final Pattern ADD = Pattern.compile(
            "^(?:add|sum\\s+of|plus)\\s+(.+?)\\s+(?:and|to|plus)\\s+(.+)$");
    private static final Pattern SUB = Pattern.compile(
            "^(?:subtract|take)\\s+(.+?)\\s+from\\s+(.+)$");
    private static final Pattern MUL = Pattern.compile(
            "^(?:multiply|product\\s+of)\\s+(.+?)\\s+(?:and|by|times)\\s+(.+)$");
    private static final Pattern DIV = Pattern.compile(
            "^(?:divide|quotient\\s+of)\\s+(.+?)\\s+(?:by|over)\\s+(.+)$");

    /** Returns the answer text for a math request, or null when the text is not a math request. */
    public static String trySolve(String raw) {
        String s = prep(raw);
        if (s == null) {
            return null;
        }
        Matcher oc = OPEN_CALC.matcher(s);
        if (oc.matches()) {
            s = oc.group(1).trim();
        } else if (ONLY_CALC.matcher(s).matches()) {
            return null;
        }
        Matcher tail = CALC_TAIL.matcher(s);
        if (tail.find()) {
            s = s.substring(0, tail.start()).trim();
        }
        s = stripLeading(s);
        if (s.isEmpty()) {
            return null;
        }

        Matcher sq = SQRT.matcher(s);
        if (sq.matches()) {
            try {
                double x = Double.parseDouble(sq.group(1));
                if (x < 0) {
                    return "I cannot take the square root of a negative number.";
                }
                return "The answer is " + fmt(Math.sqrt(x)) + ".";
            } catch (Exception ignore) {
                return null;
            }
        }

        String expr = toExpression(s);
        if (expr == null) {
            return null;
        }
        try {
            Double v = new Parser(expr).parse();
            if (v == null) {
                return null;
            }
            return "The answer is " + fmt(v) + ".";
        } catch (ArithmeticException e) {
            return "I cannot divide by zero.";
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Returns a calculator button sequence when the user asks to do math in the calculator
     * (for example "open calculator and 12 times 8"), or null otherwise.
     */
    public static String calculatorExpression(String raw) {
        String s = prep(raw);
        if (s == null) {
            return null;
        }
        boolean explicit = false;
        Matcher oc = OPEN_CALC.matcher(s);
        if (oc.matches()) {
            s = oc.group(1).trim();
            explicit = true;
        }
        Matcher tail = CALC_TAIL.matcher(s);
        if (tail.find()) {
            s = s.substring(0, tail.start()).trim();
            explicit = true;
        }
        if (!explicit) {
            return null;
        }
        s = stripLeading(s);
        String expr = toExpression(s);
        if (expr == null || !expr.matches("[0-9+\\-*/%.]+")) {
            return null;
        }
        return expr;
    }

    private static String prep(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        s = s.replace("×", "*").replace("÷", "/").replace("−", "-");
        s = s.replaceAll("[?!.]+$", "").trim();
        s = WAKE.matcher(s).replaceFirst("");
        s = s.replaceAll("\\s+", " ").trim();
        return s.isEmpty() ? null : s;
    }

    private static String stripLeading(String s) {
        for (int i = 0; i < 8; i++) {
            String before = s;
            Matcher p = POLITE.matcher(s);
            if (p.find()) {
                s = s.substring(p.end());
            }
            Matcher l = LEAD.matcher(s);
            if (l.find()) {
                s = s.substring(l.end());
            }
            s = s.trim();
            if (s.equals(before)) {
                break;
            }
        }
        return s;
    }

    private static String toExpression(String s) {
        s = s.trim();
        Matcher pm = PERCENT_OF.matcher(s);
        StringBuffer sp = new StringBuffer();
        while (pm.find()) {
            pm.appendReplacement(sp, Matcher.quoteReplacement(
                    "((" + pm.group(1) + "/100)*" + pm.group(2) + ")"));
        }
        pm.appendTail(sp);
        s = sp.toString();

        Matcher m;
        if ((m = ADD.matcher(s)).matches()) {
            s = "(" + m.group(1) + ")+(" + m.group(2) + ")";
        } else if ((m = SUB.matcher(s)).matches()) {
            s = "(" + m.group(2) + ")-(" + m.group(1) + ")";
        } else if ((m = MUL.matcher(s)).matches()) {
            s = "(" + m.group(1) + ")*(" + m.group(2) + ")";
        } else if ((m = DIV.matcher(s)).matches()) {
            s = "(" + m.group(1) + ")/(" + m.group(2) + ")";
        }

        s = s.replace("multiplied by", "*")
                .replace("divided by", "/")
                .replace("to the power of", "^")
                .replace("power of", "^")
                .replace("times", "*")
                .replace("plus", "+")
                .replace("minus", "-")
                .replace("squared", "^2")
                .replace("cubed", "^3");
        s = s.replaceAll("(\\d)\\s*x\\s*(\\d)", "$1*$2");
        s = s.replaceAll("\\s+", "");
        if (s.isEmpty() || !s.matches("[0-9+\\-*/^%().]+")) {
            return null;
        }
        if (!s.matches(".*[+\\-*/^%].*")) {
            return null;
        }
        return s;
    }

    private static String fmt(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9 && Math.abs(v) < 1e15) {
            return String.valueOf((long) Math.rint(v));
        }
        try {
            return BigDecimal.valueOf(v).setScale(8, RoundingMode.HALF_UP)
                    .stripTrailingZeros().toPlainString();
        } catch (Exception e) {
            return String.valueOf(v);
        }
    }

    /** Recursive-descent parser for + - * / % ^ and parentheses. */
    private static final class Parser {
        private final String s;
        private int pos;

        Parser(String s) {
            this.s = s;
        }

        Double parse() {
            try {
                double v = expr();
                if (pos != s.length() || Double.isNaN(v) || Double.isInfinite(v)) {
                    return null;
                }
                return v;
            } catch (ArithmeticException e) {
                throw e;
            } catch (RuntimeException e) {
                return null;
            }
        }

        private double expr() {
            double v = term();
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == '+') {
                    pos++;
                    v += term();
                } else if (c == '-') {
                    pos++;
                    v -= term();
                } else {
                    break;
                }
            }
            return v;
        }

        private double term() {
            double v = power();
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == '*') {
                    pos++;
                    v *= power();
                } else if (c == '/') {
                    pos++;
                    double d = power();
                    if (d == 0) {
                        throw new ArithmeticException("divide by zero");
                    }
                    v /= d;
                } else if (c == '%') {
                    pos++;
                    double d = power();
                    if (d == 0) {
                        throw new ArithmeticException("divide by zero");
                    }
                    v %= d;
                } else {
                    break;
                }
            }
            return v;
        }

        private double power() {
            double v = unary();
            if (pos < s.length() && s.charAt(pos) == '^') {
                pos++;
                v = Math.pow(v, power());
            }
            return v;
        }

        private double unary() {
            if (pos < s.length() && s.charAt(pos) == '-') {
                pos++;
                return -unary();
            }
            if (pos < s.length() && s.charAt(pos) == '+') {
                pos++;
                return unary();
            }
            return primary();
        }

        private double primary() {
            if (pos >= s.length()) {
                throw new RuntimeException("end");
            }
            char c = s.charAt(pos);
            if (c == '(') {
                pos++;
                double v = expr();
                if (pos >= s.length() || s.charAt(pos) != ')') {
                    throw new RuntimeException("paren");
                }
                pos++;
                return v;
            }
            int start = pos;
            while (pos < s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '.')) {
                pos++;
            }
            if (start == pos) {
                throw new RuntimeException("number");
            }
            return Double.parseDouble(s.substring(start, pos));
        }
    }
}
