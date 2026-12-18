import org.codehaus.groovy.control.CompilationUnit
import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.Phases

// Read the argument from the binding, so that the static type check knows its type.
String path = ((String[]) binding.getVariable('args'))[0]
CompilerConfiguration cfg = new CompilerConfiguration()
cfg.sourceEncoding = 'UTF-8'
CompilationUnit cu = new CompilationUnit(cfg)
cu.addSource(new File(path))
cu.compile(Phases.CONVERSION)
println "PARSE OK  " + path + "  classes=" + cu.getAST().getClasses().collect { it.name }.join(", ")
