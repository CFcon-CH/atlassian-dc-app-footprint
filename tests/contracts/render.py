from pathlib import Path
import re
import sys

bundle, out = map(Path, sys.argv[1:3])
out.mkdir(exist_ok=True)
jira, conf, probe = [(bundle / f'{name}.groovy').read_text(encoding='utf-8') for name in (
    'jiraDCappFootprint', 'confluenceDCappFootprint', 'scriptRunnerRegistryProbe')]
fixture = Path(__file__).resolve().parent

def exactly(pattern, source):
    found = re.findall(pattern, source, re.M | re.S)
    assert len(found) == 1, (pattern, len(found))
    return found[0]

def block(name, source):
    return exactly(rf'^(?:abstract |final )?class {name}\b[^\n]*\{{\n.*?^}}\n', source)

def method(name, source, depth=4):
    indent = ' ' * depth
    return exactly(rf'^{indent}(?![ \t])(?:static )?[\w<>, ?\[\]]+? {name}\([^\n]*\n.*?^{indent}}}\n', source)

def has_class(name, source):
    return re.search(rf'^class {name}\b', source, re.M) is not None

for name, source, cls, label in [('confluence', conf, 'Db', 'appFootprint-callback'),
                                 ('probe', probe, 'RegistryProbe', 'scriptRunnerRegistryProbe-callback')]:
    body = block(cls, source)
    constant = exactly(r'^    static final String CONNECTION_CALLBACK = .*?\n', body)
    selected = constant + method('withConnection', body)
    if cls == 'Db':
        selected += method('callback', body)
    else:
        selected += method('duck', body)
    common = block('SalCallback', source) if has_class('SalCallback', source) else ''
    selected = selected.replace('com.atlassian.sal.api.rdbms.ConnectionCallback', 'FixtureCallback')
    payload = (fixture / 'sal-contract.groovy').read_text(encoding='utf-8')
    payload = payload.replace('// WIRING INSERT', common + '\nclass Boundary {\n' + selected + '}')
    (out / f'{name}-sal.groovy').write_text(payload, encoding='utf-8', newline='\n')

for name, source in [('jira', jira), ('confluence', conf)]:
    adapter = block('PageExport', source)
    if re.search(r'^abstract class PageExportPolicy\b', source, re.M):
        policy = block('PageExportPolicy', source)
    else:
        policy = adapter
    selected = method('innermostAncestor', adapter) + ''.join(method(n, policy) for n in (
        'str', 'lng', 'errorDetail', 'moveDecision'))
    if 'protected static Map<String, Object> copyEntries(' in policy:
        selected += method('sub', policy) + method('copyEntries', policy)
    else:
        selected += method('sub', adapter)
    if name == 'jira':
        selected += method('copyMap', adapter)
    selected += ''.join(exactly(rf'^    static final String {n} = .*?\n', policy) for n in (
        'MOVE_REQUESTED', 'MOVE_NOT_REQUESTED', 'MOVE_ALREADY_THERE'))
    location = fixture.parents[1] / 'jira/tests' if name == 'jira' else fixture
    payload = (location / f'{name}-page-contract.groovy').read_text(encoding='utf-8')
    payload = payload.replace('// PAGE POLICY INSERT', 'class PageExport {\n' + selected + '}')
    if name == 'jira':
        payload = payload.replace('// WRITE BOUNDARY INSERT', method('confluenceCall', source, 0) +
                                  method('confluenceWritePage', source, 0))
    else:
        signature = '        if (existingPage == null) {\n            Page fresh = new Page()'
        stop = '    /* Browse URL of the written page, built from this instance'
        start = source.index(signature)
        body = '    try {\n' + source[start:source.index(stop, start)]
        payload = payload.replace('// WRITE BOUNDARY INSERT', body)
    (out / f'{name}-page.groovy').write_text(payload, encoding='utf-8', newline='\n')
