package com.graphimpact.common;

import java.util.List;

/**
 * Method identity scheme: {@code <declaring class FQN>#<name>(<simple erased param types>)}.
 * Constructors use the name {@code <init>}. Example: {@code com.shop.payment.PaymentService#processPayment(Order,String)}.
 * Overloads are distinguished by parameter types; methods with the same name in different classes are distinct.
 */
public final class MethodIds {
    public static final String CONSTRUCTOR = "<init>";

    private MethodIds() {
    }

    public static String of(String classFqn, String name, List<String> simpleParamTypes) {
        return classFqn + "#" + name + "(" + String.join(",", simpleParamTypes) + ")";
    }

    public static String classOf(String methodId) {
        int i = methodId.indexOf('#');
        return i < 0 ? methodId : methodId.substring(0, i);
    }

    public static String nameOf(String methodId) {
        int i = methodId.indexOf('#');
        int p = methodId.indexOf('(', i);
        return methodId.substring(i + 1, p < 0 ? methodId.length() : p);
    }

    /** Human friendly label, e.g. {@code PaymentService.processPayment(Order)}. */
    public static String shortLabel(String methodId) {
        String cls = TypeNames.simpleClassName(classOf(methodId));
        int i = methodId.indexOf('#');
        String rest = methodId.substring(i + 1);
        if (rest.startsWith(CONSTRUCTOR)) {
            rest = cls + rest.substring(CONSTRUCTOR.length());
            return "new " + rest;
        }
        return cls + "." + rest;
    }

    /** Graph-wide unique key: namespace + "::" + local id. */
    public static String uid(String namespace, String id) {
        return namespace + "::" + id;
    }

    public static String localId(String uid) {
        int i = uid.indexOf("::");
        return i < 0 ? uid : uid.substring(i + 2);
    }
}
