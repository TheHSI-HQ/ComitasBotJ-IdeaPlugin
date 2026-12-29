
package cloud.thehsi.comitasbotj.ideaplugin

import com.intellij.execution.RunManager
import com.intellij.icons.AllIcons
import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.ide.wizard.GeneratorNewProjectWizard
import com.intellij.ide.wizard.NewProjectWizardBaseStep
import com.intellij.ide.wizard.NewProjectWizardChainStep.Companion.nextStep
import com.intellij.ide.wizard.NewProjectWizardStep
import com.intellij.ide.wizard.RootNewProjectWizardStep
import com.intellij.ide.wizard.AbstractNewProjectWizardStep
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.bindText
import org.jetbrains.idea.maven.execution.MavenRunConfiguration
import org.jetbrains.idea.maven.execution.MavenRunConfigurationType
import org.jetbrains.idea.maven.execution.MavenRunnerParameters
import org.jetbrains.idea.maven.project.MavenProjectsManager
import java.nio.file.Path
import java.util.UUID
import javax.lang.model.SourceVersion

class MyProjectGenerator : GeneratorNewProjectWizard {
    override val id = "COMITAS_PLUGIN"
    override val name = "ComitasBotJ Plugin"
    override val icon = AllIcons.Nodes.Plugin

    override fun createStep(context: WizardContext): NewProjectWizardStep =
        RootNewProjectWizardStep(context)
            .nextStep(::NewProjectWizardBaseStep)
            .nextStep(::MyCustomStep)
}

class MyCustomStep(parent: NewProjectWizardStep) :
    AbstractNewProjectWizardStep(parent) {

    val groupIdProperty = propertyGraph.property("com.example")
    val versionProperty = propertyGraph.property("1.0.0")
    val targetVersionProperty = propertyGraph.property("1.0.18")
    val uuidProperty = propertyGraph.property(UUID.randomUUID().toString())

    override fun setupUI(builder: Panel) {
        builder.apply {
            row("Group ID:") {
                textField().bindText(groupIdProperty)
            }
            row("Version:") {
                textField().bindText(versionProperty)
            }
            row("UUID:") {
                textField().bindText(uuidProperty)
            }
            row("Target version:") {
                textField().bindText(targetVersionProperty)
            }
        }
    }

    override fun setupProject(project: Project) {
        val groupId = groupIdProperty.get()
        val version = versionProperty.get()
        val targetVersion = targetVersionProperty.get()
        val uuid = uuidProperty.get()
        val name = context.projectName ?: project.name

        val projectDir = context.projectFileDirectory
            .let { Path.of(it) }
            ?: return

        // The project name and group ID may contain characters
        // that Java or Maven reject.
        val packageName = (groupId.split(".") + name)
            .joinToString(".") { toJavaIdentifier(it) }

        val artifactId = name.replace(
            Regex("[^A-Za-z0-9_.-]"),
            "-"
        )

        val placeholders = mapOf(
            "NAME" to name,
            "PACKAGE" to packageName,
            "ARTIFACT_ID" to artifactId,
            "GROUP_ID" to groupId,
            "VERSION" to version,
            "TARGET_VERSION" to targetVersion,
            "UUID" to uuid
        )

        val vfsRoot = LocalFileSystem.getInstance()
            .refreshAndFindFileByNioFile(projectDir)
            ?: throw IllegalStateException("Could not resolve project dir")

        WriteAction.runAndWait<RuntimeException> {
            createFileFromTemplate(
                vfsRoot,
                "pom.xml",
                "templates/pom.xml",
                placeholders
            )

            val srcDir = VfsUtil.createDirectoryIfMissing(
                vfsRoot,
                "src/main/java/" + packageName.replace('.', '/')
            )

            val resDir = VfsUtil.createDirectoryIfMissing(
                vfsRoot,
                "src/main/resources"
            )

            createFileFromTemplate(
                srcDir,
                "Main.java",
                "templates/Main.java",
                placeholders
            )

            createFileFromTemplate(
                resDir,
                "plugin.properties",
                "templates/plugin.properties",
                placeholders
            )
        }

        // Refresh generated files.
        VfsUtil.markDirtyAndRefresh(true, true, true, vfsRoot)

        val pomFile = vfsRoot.findChild("pom.xml") ?: return

        // Public Maven API: register the generated pom.xml.
        MavenProjectsManager.getInstance(project)
            .addManagedFilesOrUnignore(listOf(pomFile))

        // Create the Maven build configuration.
        val runManager = RunManager.getInstance(project)
        val factory = MavenRunConfigurationType.getInstance()
            .configurationFactories[0]

        val settings = runManager.createConfiguration(
            "Build $name",
            factory
        )

        val mavenConfig = settings.configuration
                as MavenRunConfiguration

        mavenConfig.runnerParameters = MavenRunnerParameters(
            true,
            vfsRoot.path,
            "pom.xml",
            listOf("package"),
            emptyList<String>(),
            emptyList<String>()
        )

        runManager.addConfiguration(settings)
        runManager.selectedConfiguration = settings
    }

    private fun toJavaIdentifier(value: String): String {
        var result = value.replace(
            Regex("[^A-Za-z0-9_]"),
            "_"
        )

        if (result.firstOrNull()?.isDigit() != false) {
            result = "_$result"
        }

        if (SourceVersion.isKeyword(result)) {
            result = "${result}_"
        }

        return result
    }

    private fun createFileFromTemplate(
        dir: VirtualFile,
        fileName: String,
        resourcePath: String,
        placeholders: Map<String, String>
    ) {
        val stream = javaClass.classLoader
            .getResourceAsStream(resourcePath)
            ?: throw IllegalStateException(
                "Template resource not found on classpath: $resourcePath"
            )

        val templateText = stream.bufferedReader().use {
            it.readText()
        }

        val content = placeholders.entries.fold(templateText) {
                text, (key, value) ->
            text.replace("\${$key}", value)
        }

        val file = dir.findOrCreateChildData(this, fileName)
        VfsUtil.saveText(file, content)
    }
}
