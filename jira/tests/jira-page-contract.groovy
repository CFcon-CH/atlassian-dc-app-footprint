import groovy.json.JsonOutput
import groovy.json.JsonSlurper

// PAGE POLICY INSERT

class Request {
    enum MethodType { POST, PUT, GET }
}
class CredentialsRequiredException extends Exception {}
class ApplicationLinkRequestFactory {
    final List<Map> calls = []
    final Queue<Object> replies = new LinkedList<Object>()
    FakeRequest createRequest(Request.MethodType method, String url) {
        FakeRequest request = new FakeRequest(calls, replies, method, url)
        request
    }
}
class FakeRequest {
    List<Map> calls
    Queue<Object> replies
    Request.MethodType method
    String url
    Map headers = [:]
    String body
    FakeRequest(List<Map> calls, Queue<Object> replies, Request.MethodType method, String url) {
        this.calls = calls
        this.replies = replies
        this.method = method
        this.url = url
    }
    void addHeader(String key, String value) { headers[key] = value }
    void setRequestBody(String value) { body = value }
    String execute() {
        calls << [method: method.name(), url: url, headers: headers,
                  body: body == null ? null : new JsonSlurper().parseText(body)]
        Object result = replies.remove()
        if (result instanceof Exception) { throw (Exception) result }
        JsonOutput.toJson(result)
    }
}

// WRITE BOUNDARY INSERT

ApplicationLinkRequestFactory factory = new ApplicationLinkRequestFactory()
factory.replies.addAll([new IllegalStateException('move rejected'), [id: '22', version: [number: 6]],
                        [id: '22', ancestors: [[id: '3'], [id: ' 9 '], [:]], version: [number: 7]]])
Map written = confluenceWritePage(factory, 'SPACE', 'Report', '<p>body</p>', '9', '22', 5, 'move')
assert written.ok && written.parentMeasured && written.actualParentId == '9' && written.version == 7
assert written.parentSendError.contains('move rejected')
assert factory.calls*.method == ['PUT', 'PUT', 'GET']
assert factory.calls*.url == ['/rest/api/content/22', '/rest/api/content/22', '/rest/api/content/22?expand=version,ancestors']
assert factory.calls[0].headers == ['Accept': 'application/json', 'Content-Type': 'application/json']
assert factory.calls[0].body.ancestors == [[id: '9']]
assert !factory.calls[1].body.containsKey('ancestors')
assert factory.calls[1].body.version == factory.calls[0].body.version
assert factory.calls[1].body.version.number == 6
assert factory.calls[0].body.body.storage == [value: '<p>body</p>', representation: 'storage']
assert factory.calls[2].body == null && factory.calls[2].headers == ['Accept': 'application/json']

ApplicationLinkRequestFactory create = new ApplicationLinkRequestFactory()
create.replies.addAll([[id: '44'], [id: '44', ancestors: []]])
assert confluenceWritePage(create, 'SPACE', 'Report', '<p>body</p>', null, null, 0, 'not-requested').parentMeasured
assert create.calls*.method == ['POST', 'GET']
assert !create.calls[0].body.containsKey('ancestors')
assert PageExport.innermostAncestor([:]) == [measured: false, parentId: null]
assert PageExport.innermostAncestor([ancestors: []]) == [measured: true, parentId: null]
println 'Jira REST write and parent determination passed'
