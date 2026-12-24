/* Runs the complete registry probe through its registered endpoint.
 *
 * Real: the SAL and JAX-RS interfaces, Jersey's response builder and the H2 engine, each
 * in the version the Confluence release named by args[0] ships (tools/platform-jars.txt).
 * Simulated: ScriptRunner's base class, and Confluence's side of the SAL interfaces. */
import com.atlassian.sal.api.component.ComponentLocator
import com.atlassian.sal.api.rdbms.ConnectionCallback
import com.atlassian.sal.api.rdbms.TransactionalExecutor
import com.atlassian.sal.api.rdbms.TransactionalExecutorFactory
import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate
import groovy.json.JsonSlurper
import io.atlassian.fugue.Option

import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Statement

/* An H2 database behind the connection SAL hands out. It records every statement, refuses
 * every connection call the probe has no reason to make, and lets a test replace or fail
 * a single call. */
class Database {
    final Connection real
    final List<String> statements = []
    Closure intercept = { String call, List values -> null }

    Database(String options, List<String> script) {
        real = DriverManager.getConnection('jdbc:h2:mem:' + options, 'sa', '')
        Statement statement = real.createStatement()
        script.each { String sql -> statement.execute(sql) }
        statement.close()
    }

    Connection connection() {
        return (Connection) watch(Connection, real)
    }

    Object watch(Class type, Object target) {
        Database database = this
        return Proxy.newProxyInstance(Database.classLoader, [type] as Class[], new InvocationHandler() {
            Object invoke(Object proxy, Method method, Object[] arguments) {
                return database.forward(type, target, method, arguments == null ? [] : arguments.toList())
            }
        })
    }

    Object forward(Class type, Object target, Method method, List values) {
        if (type == Connection && !(method.name in ['getMetaData', 'prepareStatement'])) {
            throw new SQLException('unexpected connection call: ' + method.name)
        }
        if (method.name == 'prepareStatement') {
            statements.add((String) values[0])
        }
        Object replacement = intercept.call(method.name, values)
        if (replacement != null) {
            return replacement
        }
        try {
            Object result = method.invoke(target, values as Object[])
            return result instanceof DatabaseMetaData ? watch(DatabaseMetaData, result) : result
        } catch (InvocationTargetException failure) {
            throw failure.targetException
        }
    }
}

class HostExecutor implements TransactionalExecutor {
    Database database
    Closure afterCallback

    public <A> A execute(ConnectionCallback<A> callback) {
        A result = callback.execute(database.connection())
        afterCallback?.call()
        return result
    }
    Option<String> getSchemaName() { throw new UnsupportedOperationException('getSchemaName') }
    TransactionalExecutor readOnly() { throw new UnsupportedOperationException('readOnly') }
    TransactionalExecutor readWrite() { throw new UnsupportedOperationException('readWrite') }
    TransactionalExecutor newTransaction() { throw new UnsupportedOperationException('newTransaction') }
    TransactionalExecutor existingTransaction() { throw new UnsupportedOperationException('existingTransaction') }
}

/* createReadOnly() is SAL's own default method, so a writable request arrives here too. */
class HostExecutorFactory implements TransactionalExecutorFactory {
    TransactionalExecutor executor
    final List<List<Boolean>> requests = []

    TransactionalExecutor createExecutor(boolean readOnly, boolean requiresNew) {
        requests.add([readOnly, requiresNew])
        return executor
    }
}

class HostLocator extends ComponentLocator {
    Closure lookup

    protected <T> T getComponentInternal(Class<T> type) { return (T) lookup.call(type) }
    protected <T> T getComponentInternal(Class<T> type, String key) { throw new UnsupportedOperationException(key) }
    protected <T> Collection<T> getComponentsInternal(Class<T> type) { throw new UnsupportedOperationException() }
}

String profile = args[0]
String jaxRs = ['confluence-9.2': 'javax', 'confluence-10.2': 'jakarta' ][profile]
assert jaxRs != null: "unknown profile ${profile}"

CustomEndpointDelegate script = (CustomEndpointDelegate) Class.forName('scriptRunnerRegistryProbe')
    .getDeclaredConstructor().newInstance()
script.run()
Map endpoint = script.endpoints['scriptRunnerRegistryProbe']
Class probe = Class.forName('RegistryProbe')

Closure parameters = { Map<String, String> values ->
    Object map = Class.forName(jaxRs + '.ws.rs.core.MultivaluedHashMap').getDeclaredConstructor().newInstance()
    values.each { String name, String value -> map.putSingle(name, value) }
    return map
}

/* One administrator request, answered with the parsed body plus the raw response. */
Closure ask = { Closure lookup, Map<String, String> values ->
    ComponentLocator.setComponentLocator(new HostLocator(lookup: lookup))
    Object response = endpoint.handler.call(parameters(values), '')
    return [json: new JsonSlurper().parseText((String) response.entity), response: response]
}
Closure factoryFor = { Database database, Closure afterCallback = null ->
    return new HostExecutorFactory(executor: new HostExecutor(database: database, afterCallback: afterCallback))
}
Closure read = { Database database, Map<String, String> values ->
    HostExecutorFactory factory = factoryFor(database)
    Map json = ask({ Class type ->
        assert type == TransactionalExecutorFactory
        return factory
    }, values).json
    assert factory.requests == [[true, false]]: 'exactly one read-only executor'
    assert database.statements.every { String sql -> sql.startsWith('SELECT COUNT(*) FROM ') }
    return json
}
Closure refuse = { String message -> throw new SQLException(message) }

int passed = 0
List<String> failures = []
Closure test = { String name, Closure body ->
    try {
        body.call()
        passed++
    } catch (Throwable failure) {
        failures.add(name + '\n' + failure)
    }
}

String registry = 'CREATE TABLE "AO_1_REGISTRY" ("ID" INT, "NAME" VARCHAR(80), "BODY" CLOB)'
String registryRow = 'INSERT INTO "AO_1_REGISTRY" VALUES (1, \'other\', \'neighbor-secret key=macro-17 end\')'
String pluginSetting = 'CREATE TABLE PLUGIN_SETTING (ID INT, SETTING_VALUE VARCHAR(80))'

test('one GET endpoint is registered, for Confluence administrators only') {
    assert script.endpoints.keySet().toList() == ['scriptRunnerRegistryProbe']
    assert endpoint.options == [httpMethod: 'GET', groups: ['confluence-administrators']]
}

test('a hit names table and column and never the value next to the marker') {
    Database database = new Database('', [registry, registryRow,
        'CREATE TABLE "AO_2_EMPTY" ("NAME" VARCHAR(80))',
        'CREATE TABLE CONTENT (TITLE VARCHAR(80))', "INSERT INTO CONTENT VALUES ('macro-17')"])
    Map answer = ask({ Class type -> factoryFor(database) }, [marker: ' macro-17 '])
    assert answer.response.status == 200
    assert answer.response.mediaType.toString() == 'application/json;charset=UTF-8'
    assert !answer.response.entity.contains('neighbor-secret')
    Map json = answer.json
    assert json.verdict == 'HIT. See markerHits.'
    assert json.markerHits == ['AO_1_REGISTRY.BODY']
    assert json.database == 'H2'
    assert [json.tablesVisible, json.activeObjectsTables, json.candidatesExamined] == [3, 2, 2]
    assert [json.tablesSearched, json.tablesSkippedEmpty] == [1, 1]
    assert [json.comparisonsMade, json.comparisonsFailed] == [2, 0]
    assert [json.tablesTruncated, json.candidatesTruncated, json.budgetExhausted] == [false, false, false]
    assert json.candidates == [[table: 'AO_1_REGISTRY', rows: 1, columns: ['ID', 'NAME', 'BODY'],
                                comparableColumns: 2, markerInColumns: ['BODY'], comparisonsFailed: 0]]
}

test('without a marker the probe inventories and draws no conclusion') {
    Database database = new Database('', [registry, registryRow, pluginSetting])
    Map json = read(database, [verbose: 'TRUE'])
    assert json.markerSupplied == false
    assert json.comparisonsMade == 0
    assert !json.containsKey('verdict')
    assert json.pluginSetting == [rows: 0]
    assert json.candidates == [[table: 'AO_1_REGISTRY', rows: 1, columns: ['ID', 'NAME', 'BODY'], comparableColumns: 2]]
    assert !database.statements.any { String sql -> sql.contains('LIKE') }
    assert read(database, [:]).candidates == []
    ComponentLocator.setComponentLocator(new HostLocator(lookup: { Class type -> factoryFor(database) }))
    assert probe.run(null, false, 0L, 10).markerSupplied == false
}

test('a complete search without a hit says what it covered') {
    Database database = new Database('', [registry, registryRow, 'CREATE TABLE "AO_2_EMPTY" ("NAME" VARCHAR(80))',
        pluginSetting, "INSERT INTO PLUGIN_SETTING VALUES (1, 'x')"])
    Map json = read(database, [marker: 'absent', verbose: 'true', budgetMs: '0'])
    assert json.verdict == 'SEARCHED, NO HIT in 3 comparisons across 1 non-empty tables. ' +
        'Absence still holds only for the columns a LIKE can be applied to.'
    assert json.candidates[1].markerSearch == 'skipped, table is empty'
    assert json.pluginSetting == [rows: 1, markerInColumns: [], failures: []]
}

test('a marker is data, not SQL') {
    Database database = new Database('', [registry, 'INSERT INTO "AO_1_REGISTRY" VALUES (1, \'a\'\' OR 1=1 --\', \'\')'])
    assert read(database, [marker: "a' OR 1=1 --"]).markerHits == ['AO_1_REGISTRY.NAME']
}

test('names are found where the database folds unquoted names to lower case, as PostgreSQL does') {
    Database database = new Database(';MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE', [
        'CREATE TABLE "AO_1_REGISTRY" ("KEY" VARCHAR(80))', 'INSERT INTO "AO_1_REGISTRY" VALUES (\'macro-17\')',
        'CREATE TABLE plugin_setting (setting_value VARCHAR(80))', "INSERT INTO plugin_setting VALUES ('macro-17')"])
    Map json = read(database, [marker: 'macro-17'])
    assert json.markerHits == ['AO_1_REGISTRY.KEY', 'plugin_setting.setting_value']
    assert json.comparisonsFailed == 0
    assert json.candidates[0].rows == 1
}

test('a table name that is not a plain identifier never reaches a statement') {
    Database database = new Database('', [registry, registryRow, 'CREATE TABLE "AO_2 BAD" ("NAME" VARCHAR(80))',
        'INSERT INTO "AO_2 BAD" VALUES (\'macro-17\')'])
    Map json = read(database, [marker: 'absent'])
    assert !database.statements.any { String sql -> sql.contains('BAD') }
    assert json.candidates == [[table: 'AO_2 BAD', rows: null,
        rowsFailure: 'IllegalArgumentException: not a plain identifier: AO_2 BAD', columns: ['NAME'],
        comparableColumns: 1, markerInColumns: [], comparisonsFailed: 1,
        firstFailure: 'NAME: IllegalArgumentException: not a plain identifier: AO_2 BAD']]
    assert json.verdict.startsWith('INCOMPLETE. 1 of 3 comparisons failed')
    assert !probe.plainIdentifier(null)
}

test('every column of a wide table is searched') {
    String columns = (1..65).collect { int n -> "\"C${n}\" VARCHAR(20)" }.join(', ')
    Database database = new Database('', ["CREATE TABLE \"AO_1_WIDE\" (${columns})".toString(),
        'INSERT INTO "AO_1_WIDE" ("C65") VALUES (\'macro-17\')'])
    assert read(database, [marker: 'macro-17']).markerHits == ['AO_1_WIDE.C65']
}

test('a failed comparison is counted and named, never read as a miss') {
    Database database = new Database('', [registry, registryRow, pluginSetting])
    database.intercept = { String call, List values ->
        call == 'prepareStatement' && values[0].contains(' LIKE ') ? refuse('ORA-00932: inconsistent datatypes') : null
    }
    Map json = read(database, [marker: 'macro-17'])
    assert json.verdict.startsWith('INCOMPLETE. 3 of 3 comparisons failed')
    assert json.markerHits == []
    assert json.candidates[0].comparisonsFailed == 2
    assert json.candidates[0].firstFailure == 'NAME: SQLException: ORA-00932: inconsistent datatypes'
    assert json.pluginSetting.failures == ['SETTING_VALUE: SQLException: ORA-00932: inconsistent datatypes']
}

test('an unreadable table keeps its reason and leaves the search incomplete') {
    Database database = new Database('', [registry, registryRow, 'CREATE TABLE "AO_2_OTHER" ("NAME" VARCHAR(80))',
        'INSERT INTO "AO_2_OTHER" VALUES (\'x\')', pluginSetting])
    database.intercept = { String call, List values ->
        if (call == 'prepareStatement' && values[0].contains('AO_1_REGISTRY') && !values[0].contains(' LIKE ')) {
            refuse('count refused')
        }
        return call == 'getColumns' && values[2] != 'AO_1_REGISTRY' ? refuse('columns refused') : null
    }
    Map json = read(database, [marker: 'absent'])
    assert json.candidates*.table == ['AO_1_REGISTRY', 'AO_2_OTHER']
    assert json.candidates[0].rows == null
    assert json.candidates[0].rowsFailure == 'SQLException: count refused'
    assert json.candidates[1].columnsFailure == 'SQLException: columns refused'
    assert json.pluginSetting == [rows: 0, failure: 'SQLException: columns refused']
    assert json.comparisonsMade == 2
    assert json.verdict.startsWith('INCOMPLETE. the columns of 2 tables could not be read')
}

test('a time budget that ran out never reads like a complete search') {
    Database database = new Database('', [registry, registryRow])
    database.intercept = { String call, List values ->
        if (call == 'getColumns') {
            sleep(20)
        }
        return null
    }
    Map json = read(database, [marker: 'macro-17', budgetMs: '1'])
    assert json.budgetExhausted
    assert json.candidates[0].markerSearch == 'not measured, time budget exhausted'
    assert json.verdict.startsWith('NOT SEARCHED.')

    database.intercept = { String call, List values ->
        if (call == 'prepareStatement' && values[0].contains(' LIKE ')) {
            sleep(3100)
        }
        return null
    }
    json = read(database, [marker: 'macro-17', budgetMs: '3000'])
    assert json.budgetExhausted
    assert json.comparisonsMade == 1
    assert json.verdict.startsWith('INCOMPLETE. the time budget ran out')
}

test('a table cap that bites never reads like a complete search') {
    Database database = new Database('', [registry, registryRow, 'CREATE TABLE "AO_2_OTHER" ("NAME" VARCHAR(80))',
        'INSERT INTO "AO_2_OTHER" VALUES (\'absent-from-the-first\')'])
    Map json = read(database, [marker: 'absent', tables: '1'])
    assert json.candidatesTruncated
    assert json.candidatesExamined == 1
    assert json.verdict.startsWith('INCOMPLETE. a cap cut the list of tables')
}

test('a truncated or damaged catalogue is reported') {
    Database database = new Database('', [registry, registryRow])
    List<String> names = ['AO_1_REGISTRY', null] + (1..4000).collect { int n -> 'T_' + n }
    int row = -1
    boolean closed = false
    ResultSet catalogue = [next: { -> ++row < names.size() }, getString: { String column -> names[row] },
                           close: { -> closed = true }] as ResultSet
    database.intercept = { String call, List values -> call == 'getTables' ? catalogue : null }
    Map json = read(database, [marker: 'absent'])
    assert closed
    assert json.tablesVisible == 4000
    assert json.tablesTruncated
    assert json.activeObjectsTables == 1
    assert json.verdict.startsWith('INCOMPLETE. a cap cut the list of tables')
}

test('an empty catalogue is a suspect read path, not an absence') {
    Map json = read(new Database('', []), [marker: 'macro-17'])
    assert json.tablesVisible == 0
    assert json.failure.startsWith('The catalogue returned no table at all.')
    assert json.verdict.startsWith('NOT SEARCHED.')
}

test('no executor means no finding') {
    [[{ Class type -> throw new IllegalStateException('no host component') },
      'could not be obtained: IllegalStateException: no host component.'],
     [{ Class type -> null }, 'resolved but no component was returned.']].each { Closure lookup, String reason ->
        Map json = ask(lookup, [marker: 'macro-17']).json
        assert json.executorAcquired == false
        assert json.failure == 'The read-only executor factory ' + reason +
            ' No statement was attempted and nothing below is a finding.'
        assert json.markerHits == null
        assert !json.containsKey('verdict')
    }
}

test('a transaction that fails after the search leaves it incomplete') {
    Database database = new Database('', [registry, registryRow])
    HostExecutorFactory factory = factoryFor(database, { throw new IllegalStateException('connection lost') })
    Map json = ask({ Class type -> factory }, [marker: 'absent']).json
    assert json.failure == 'The read failed after the executor was acquired: IllegalStateException: connection lost. ' +
        'Any partial result above is exactly that and no absence is established.'
    assert json.verdict.startsWith('INCOMPLETE. the read stopped early')
}

test('request parameters fall back and stay within their caps') {
    Object values = parameters([word: 'x', negative: '-1', large: '50', fine: ' 7 ', blank: ' '])
    assert ['word', 'negative', 'large', 'fine', 'blank', 'missing'].collect { String name ->
        probe.longParam(values, name, 5L, 9L)
    } == [5L, 5L, 9L, 7L, 5L, 5L]
    assert probe.param(new Object(), 'marker', 'fallback') == 'fallback'
}

test('a reason carries type and message, clamped') {
    assert probe.why(null) == null
    assert probe.why(new IllegalStateException()) == 'IllegalStateException'
    String reason = probe.why(new IllegalStateException('m' * 400))
    assert reason == 'IllegalStateException: ' + 'm' * 277 + ' [clamped]'
}

failures.each { String failure -> println 'FAILED ' + failure }
assert failures.isEmpty(): "${failures.size()} of ${failures.size() + passed} registry probe tests failed on ${profile}"
println "Registry probe on ${profile}: ${passed} tests passed"
