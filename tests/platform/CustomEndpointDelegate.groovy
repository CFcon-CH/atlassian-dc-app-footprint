package com.onresolve.scriptrunner.runner.rest.common

/* Records endpoint registrations. ScriptRunner is not published, so this is the one
 * platform type the suite cannot take from its vendor. It accepts the documented form
 * only, name(Map options) { queryParams, body -> }. That ScriptRunner enforces the
 * groups it is given is ScriptRunner's own behavior and is not tested here. */
abstract class CustomEndpointDelegate extends Script {

    final Map<String, Map<String, Object>> endpoints = new LinkedHashMap<String, Map<String, Object>>()

    Object methodMissing(String name, Object arguments) {
        Object[] values = (Object[]) arguments
        if (values.length != 2 || !(values[0] instanceof Map) || !(values[1] instanceof Closure)) {
            throw new MissingMethodException(name, getClass(), values)
        }
        endpoints.put(name, [options: values[0], handler: values[1]])
        return null
    }
}
