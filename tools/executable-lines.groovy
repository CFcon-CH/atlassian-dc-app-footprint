import org.codehaus.groovy.ast.ClassCodeVisitorSupport
import org.codehaus.groovy.ast.ClassNode
import org.codehaus.groovy.ast.FieldNode
import org.codehaus.groovy.ast.expr.ConstantExpression
import org.codehaus.groovy.ast.expr.Expression
import org.codehaus.groovy.ast.stmt.BlockStatement
import org.codehaus.groovy.ast.stmt.Statement
import org.codehaus.groovy.ast.stmt.TryCatchStatement
import org.codehaus.groovy.control.CompilationUnit
import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.Phases
import org.codehaus.groovy.control.SourceUnit

/** Statement starts and non-constant field initializers, not bytecode branches. */
class ExecutableLineVisitor extends ClassCodeVisitorSupport {
    private final SortedSet<Integer> lines = new TreeSet<Integer>()
    private final SourceUnit source

    ExecutableLineVisitor(SourceUnit source) {
        this.source = source
    }

    @Override
    protected SourceUnit getSourceUnit() {
        return source
    }

    SortedSet<Integer> findLines() {
        getSourceUnit().getAST().getClasses().each { ClassNode node -> visitClass(node) }
        return lines
    }

    private void recordLine(int line) {
        if (line >= 1) lines.add(line)
    }

    @Override
    protected void visitStatement(Statement statement) {
        // Blocks and the try wrapper do not execute on their own.
        if (!(statement instanceof BlockStatement || statement instanceof TryCatchStatement)) {
            recordLine(statement.getLineNumber())
        }
        super.visitStatement(statement)
    }

    @Override
    void visitField(FieldNode field) {
        Expression initial = field.getInitialExpression()
        if (initial != null && !(initial instanceof ConstantExpression)) {
            recordLine(initial.getLineNumber())
        }
        super.visitField(field)
    }
}

String[] paths = (String[]) binding.getVariable('args')
if (paths.length != 1) throw new IllegalArgumentException('usage: executable-lines.groovy <file.groovy>')

CompilerConfiguration config = new CompilerConfiguration()
config.sourceEncoding = 'UTF-8'
CompilationUnit unit = new CompilationUnit(config)
SourceUnit source = unit.addSource(new File(paths[0]))
// CONVERSION builds the AST without resolving Jira or Confluence classes.
unit.compile(Phases.CONVERSION)
ExecutableLineVisitor visitor = new ExecutableLineVisitor(source)
visitor.findLines().each { Integer line -> println line }
