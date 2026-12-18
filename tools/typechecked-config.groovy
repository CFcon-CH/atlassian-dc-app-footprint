// Compiler configuration script for the Groovy static type check gate.
// FileSystemCompiler --configscript applies @TypeChecked to every class and
// script in the compiled unit. Nothing is skipped: no @TypeChecked(SKIP), no
// extension script that silences a message, no exclude list.
withConfig(configuration) {
    ast(groovy.transform.TypeChecked)
}
