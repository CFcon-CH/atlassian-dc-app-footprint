// Compiler configuration script for the Groovy static type check gate.
// FileSystemCompiler --configscript applies @TypeChecked to every class and
// script in the compiled unit. Nothing is skipped: no @TypeChecked(SKIP), no
// extension script that silences a message, no exclude list.
//
// The checker is the stock one with one bug fixed. Groovy 3 reports at most one
// error per source position, but StaticTypeCheckingVisitor.addError keys the
// position as (long) line << 16 + column. Java parses that as
// line << (16 + column) and takes the shift mod 64, so different positions share
// a key and every error after the first one at a shared key is silently dropped:
// lines 3 and 5 at column 47 both shift by 63, and (10640, 43) and (11272, 45)
// both give 0. PositionKeyedVisitor keeps the one-error-per-position rule with
// the exact (line, column) pair as the key. It only ever reports more errors.
import groovy.transform.TypeChecked
import org.codehaus.groovy.ast.ASTNode
import org.codehaus.groovy.ast.ClassNode
import org.codehaus.groovy.control.CompilePhase
import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.SourceUnit
import org.codehaus.groovy.control.customizers.ASTTransformationCustomizer
import org.codehaus.groovy.transform.GroovyASTTransformation
import org.codehaus.groovy.transform.StaticTypesTransformation
import org.codehaus.groovy.transform.stc.StaticTypeCheckingVisitor

@GroovyASTTransformation(phase = CompilePhase.INSTRUCTION_SELECTION)
class PositionKeyedTypeChecking extends StaticTypesTransformation {
    @Override
    protected StaticTypeCheckingVisitor newVisitor(SourceUnit unit, ClassNode node) {
        return new PositionKeyedVisitor(unit, node)
    }
}

class PositionKeyedVisitor extends StaticTypeCheckingVisitor {
    private final Set<List<Integer>> reported = new HashSet<List<Integer>>()

    PositionKeyedVisitor(SourceUnit unit, ClassNode node) {
        super(unit, node)
    }

    @Override
    void addError(String msg, ASTNode expr) {
        if (reported.add([expr.lineNumber, expr.columnNumber])) {
            typeCheckingContext.errorCollector.addErrorAndContinue(msg + '\n', expr, sourceUnit)
        }
    }
}

CompilerConfiguration config = (CompilerConfiguration) binding.getVariable('configuration')
config.addCompilationCustomizers(new ASTTransformationCustomizer(
        TypeChecked, PositionKeyedTypeChecking.name, PositionKeyedTypeChecking.classLoader))
