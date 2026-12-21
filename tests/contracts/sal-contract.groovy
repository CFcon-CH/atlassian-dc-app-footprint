import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import org.codehaus.groovy.runtime.InvokerHelper

interface FixtureCallback {
    Object execute(Object connection)
    Object unused()
}

// WIRING INSERT

class FactoryFixture {
    List<String> calls = []
    Object connection = new Object()
    FixtureCallback observed
    Object createReadOnly() {
        calls.add('createReadOnly')
        this
    }
    Object create() { throw new AssertionError('writable executor requested') }
    Object execute(FixtureCallback callback) {
        calls.add('execute')
        observed = callback
        callback.execute(connection)
    }
}

FactoryFixture factory = new FactoryFixture()
Object marker = new Object()
Object supplied = null
assert Boundary.withConnection(factory, { Object connection -> supplied = connection; marker }).is(marker)
assert supplied.is(factory.connection)
assert factory.calls == ['createReadOnly', 'execute']
FixtureCallback callback = factory.observed
assert callback.class.classLoader.is(FixtureCallback.classLoader)
assert callback.toString() == args[0]
assert callback.hashCode() == System.identityHashCode(callback)
assert callback.equals(callback)
assert !callback.equals(null)
assert callback.unused() == null
Boundary.withConnection(factory, { Object c -> c })
assert !callback.equals(factory.observed)
IllegalStateException refusal = new IllegalStateException('fixture read failed')
try {
    Boundary.withConnection(factory, { Object ignored -> throw refusal })
    assert false: 'callback must propagate the read failure'
} catch (IllegalStateException failure) {
    assert failure.is(refusal)
}
println "SAL contract passed for ${args[0]}"
