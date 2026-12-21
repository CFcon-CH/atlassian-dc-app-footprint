/* Implements the runtime SAL callback interface without linking to it at compile time. */
class SalCallback {
    static Object create(Class<?> callbackType, Closure<?> body, String label) {
        return java.lang.reflect.Proxy.newProxyInstance(
            callbackType.getClassLoader(), [callbackType] as Class[],
            new java.lang.reflect.InvocationHandler() {
                Object invoke(Object proxy, java.lang.reflect.Method method, Object[] arguments) {
                    String name = method.getName()
                    if (name == "execute") {
                        return body.call(arguments[0])
                    }
                    if (name == "toString") {
                        return label
                    }
                    if (name == "hashCode") {
                        return Integer.valueOf(System.identityHashCode(proxy))
                    }
                    if (name == "equals") {
                        return Boolean.valueOf(proxy.is(arguments[0]))
                    }
                    return null
                }
            })
    }
}
