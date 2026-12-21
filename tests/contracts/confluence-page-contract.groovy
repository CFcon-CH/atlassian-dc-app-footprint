// PAGE POLICY INSERT

class Page implements Cloneable {
    String id
    int version
    Space space
    String title
    String bodyAsString
    BodyContent bodyContent
    Object creator
    Page parentPage
    List<Page> ancestors
    List<Page> children = []
    void addChild(Page child) { children.add(child) }
    Page getParent() { parentPage }
    String getIdAsString() { id }
    Page clone() { new Page(id: id, version: version, bodyAsString: bodyAsString, parentPage: parentPage) }
}
class Space { String key }
class Outcome { String storage }
class BodyType { static final String XHTML = 'XHTML' }
class BodyContent {
    final Page page
    final String storage
    final String type
    BodyContent(Page page, String storage, String type) { this.page = page; this.storage = storage; this.type = type }
}
class AuthenticatedUserThreadLocal { static Object get() { 'fixture-user' } }
class DefaultSaveContext { static final Object SUPPRESS_NOTIFICATIONS = new Object() }
class PageManager {
    final List<List> calls = []
    void saveContentEntity(Page page, Object context) { calls << ['create', page, context] }
    void saveContentEntity(Page page, Page original, Object context) { calls << ['save', page, original, context] }
    void movePageAsChild(Page page, Page parent) { calls << ['move', page, parent] }
}
class PageLocator { Page page }
class PageService {
    final Page stored
    final List<List> reads = []
    PageService(Page stored) { this.stored = stored }
    PageLocator getTitleAndSpaceKeyPageLocator(String space, String title) {
        reads << [space, title]
        new PageLocator(page: stored)
    }
}

Map write(PageManager pageManager, PageService pageService, Page existingPage, Page parentPage) {
    Space space = new Space(key: 'SPACE')
    String title = 'Report'
    Outcome outcome = new Outcome(storage: '<p>body</p>')
    String requestedParentId = parentPage?.id
    String moveDecision = PageExport.MOVE_NOT_REQUESTED
    String moveError = null
    String pageId = null
    int writtenVersion = 0
    boolean parentReadBackOk = false
    String actualParentId = null
    Closure refuse = { int status, String stage, String message -> [status: status, stage: stage, message: message] }
// WRITE BOUNDARY INSERT
    [id: pageId, version: writtenVersion, measured: parentReadBackOk, parentId: actualParentId,
     movement: moveDecision, moveError: moveError]
}

Page first = new Page(id: '3')
Page parent = new Page(id: '9', ancestors: [first])
Page stored = new Page(id: '22', version: 7, ancestors: [first, parent, null])
PageManager manager = new PageManager()
PageService service = new PageService(stored)
Page existing = new Page(id: '22', bodyAsString: 'old', parentPage: first)
assert write(manager, service, existing, parent) == [id: '22', version: 7, measured: true, parentId: '9',
                                                    movement: 'move', moveError: null]
assert manager.calls*.first() == ['save', 'move']
assert manager.calls[0][1].is(existing) && existing.bodyAsString == '<p>body</p>'
assert !manager.calls[0][2].is(existing) && manager.calls[0][2].bodyAsString == 'old'
assert manager.calls[0][3].is(DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
assert manager.calls[1][2].is(parent)
assert service.reads == [['SPACE', 'Report']]

PageManager create = new PageManager()
assert write(create, new PageService(stored), null, parent).parentId == '9'
assert create.calls*.first() == ['create']
Page fresh = (Page) create.calls[0][1]
assert fresh.ancestors == [first, parent] && fresh.parentPage.is(parent) && parent.children == [fresh]
assert fresh.bodyContent.storage == '<p>body</p>' && fresh.bodyContent.type == 'XHTML'
assert create.calls[0][2].is(DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
assert PageExport.innermostAncestor((List<String>) null) == [measured: false, parentId: null]
assert PageExport.innermostAncestor([]) == [measured: true, parentId: null]
println 'Confluence local save, move and parent determination passed'
