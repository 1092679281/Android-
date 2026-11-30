import com.intellij.openapi.util.Disposer
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.psi.KtPsiFactory
import java.io.File
fun main(args: Array<String>) {
    val disposable = Disposer.newDisposable()
    try {
        val env = KotlinCoreEnvironment.createForProduction(disposable, CompilerConfiguration(), EnvironmentConfigFiles.JVM_CONFIG_FILES)
        val factory = KtPsiFactory(env.project, false)
        val files = File(args[0]).walkTopDown().filter { it.isFile && it.extension in setOf("kt", "kts") }.toList()
        var errors = 0
        for (file in files) {
            val psi = factory.createFile(file.name, file.readText())
            for (error in PsiTreeUtil.collectElementsOfType(psi, PsiErrorElement::class.java)) {
                println("${file.path}:${error.textOffset}: ${error.errorDescription}")
                errors++
            }
        }
        println("Kotlin PSI syntax: ${files.size} files, $errors errors (not type checking)")
        check(errors == 0)
    } finally { Disposer.dispose(disposable) }
}
