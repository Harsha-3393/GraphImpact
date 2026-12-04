package com.graphimpact.common;

/**
 * Normalises Java type names to the "simple erasure" form used in GraphImpact method identities.
 * <p>
 * Both the AST of a declaration ({@code List<Order>}, {@code Map.Entry<K,V>}, {@code String...}) and the
 * symbol solver's description of a resolved parameter ({@code java.util.List<com.shop.Order>},
 * {@code java.lang.String[]}) are mapped to the same string ({@code List}, {@code Entry}, {@code String[]}),
 * so method identities are stable whether they come from parsing or from resolution.
 */
public final class TypeNames {
    private TypeNames() {
    }

    public static String simpleErasure(String typeName) {
        if (typeName == null) {
            return "?";
        }
        String t = typeName.trim();
        boolean varargs = t.endsWith("...");
        if (varargs) {
            t = t.substring(0, t.length() - 3);
        }
        t = stripGenerics(t).replace(" ", "");
        int arrayDims = 0;
        while (t.endsWith("[]")) {
            arrayDims++;
            t = t.substring(0, t.length() - 2);
        }
        if (varargs) {
            arrayDims++;
        }
        int dot = t.lastIndexOf('.');
        if (dot >= 0) {
            t = t.substring(dot + 1);
        }
        int dollar = t.lastIndexOf('$');
        if (dollar >= 0) {
            t = t.substring(dollar + 1);
        }
        return t + "[]".repeat(arrayDims);
    }

    static String stripGenerics(String t) {
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        for (char c : t.toCharArray()) {
            if (c == '<') {
                depth++;
            } else if (c == '>') {
                depth--;
            } else if (depth == 0) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Package part of a fully qualified class name, best effort (lower-case segments). */
    public static String packageOf(String classFqn) {
        if (classFqn == null) {
            return "";
        }
        String[] parts = classFqn.split("\\.");
        StringBuilder pkg = new StringBuilder();
        for (String p : parts) {
            if (!p.isEmpty() && Character.isUpperCase(p.charAt(0))) {
                break;
            }
            if (pkg.length() > 0) {
                pkg.append('.');
            }
            pkg.append(p);
        }
        return pkg.toString();
    }

    public static String simpleClassName(String classFqn) {
        int dot = classFqn.lastIndexOf('.');
        return dot >= 0 ? classFqn.substring(dot + 1) : classFqn;
    }
}
