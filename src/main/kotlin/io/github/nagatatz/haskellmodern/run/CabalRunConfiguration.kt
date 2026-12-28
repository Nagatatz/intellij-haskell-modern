package io.github.nagatatz.haskellmodern.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.Executor
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.RunConfigurationBase
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.filters.Filter
import com.intellij.execution.filters.HyperlinkInfo
import com.intellij.execution.process.KillableColoredProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.ui.ConsoleView
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.progress.runBlockingMaybeCancellable
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.platform.eel.EelOsFamily
import com.intellij.platform.eel.provider.EelProviderUtil
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import io.github.nagatatz.haskellmodern.HaskellIcons
import io.github.nagatatz.haskellmodern.lsp.HlsLocator
import org.jdom.Element
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path
import javax.swing.JComboBox

class CabalRunType : ConfigurationTypeBase(
    "HaskellCabal", "Haskell Cabal", "Run Cabal in this project", HaskellIcons.CABAL,
) {
    init {
        addFactory(object : ConfigurationFactory(this) {
            override fun getId() = "HaskellCabal"
            override fun createTemplateConfiguration(project: Project) = CabalRunConfiguration(project, this)
        })
    }
}

internal class CabalRunConfiguration(project: Project, factory: ConfigurationFactory) :
    RunConfigurationBase<Any>(project, factory, "Cabal") {

    var command = CabalCommand.BUILD
    var directory = ""
    var target = ""
    var arguments = ""

    override fun getConfigurationEditor(): SettingsEditor<CabalRunConfiguration> = CabalEditor()

    override fun readExternal(element: Element) {
        super.readExternal(element)
        command = CabalCommand.valueOf(element.getAttributeValue("command", "BUILD"))
        directory = element.getAttributeValue("directory", "")
        target = element.getAttributeValue("target", "")
        arguments = element.getAttributeValue("arguments", "")
    }

    override fun writeExternal(element: Element) {
        super.writeExternal(element)
        element.setAttribute("command", command.name)
        element.setAttribute("directory", directory)
        element.setAttribute("target", target)
        element.setAttribute("arguments", arguments)
    }

    override fun checkConfiguration() {
        try {
            command.arguments(target, arguments)
            require(!Path.of(directory).isAbsolute) { "Use a directory relative to the IDE project" }
        } catch (e: IllegalArgumentException) {
            throw RuntimeConfigurationError(e.message ?: "Invalid Cabal configuration")
        }
    }

    internal fun createCommandLine(executable: Path, root: Path): GeneralCommandLine =
        GeneralCommandLine(executable.toString())
            .withWorkingDirectory(root)
            .withParameters(command.arguments(target, arguments))
            .withCharset(Charsets.UTF_8)

    override fun getState(executor: Executor, environment: ExecutionEnvironment) =
        object : CommandLineState(environment) {
            private lateinit var filter: GhcFilter

            override fun createConsole(executor: Executor): ConsoleView? {
                val console = super.createConsole(executor) ?: return null
                return if (command == CabalCommand.TEST) CabalTestConsole(project, console, filter) else console
            }

            override fun startProcess(): ProcessHandler {
                if (!TrustedProjects.isProjectTrusted(project)) throw ExecutionException("Trust the project before running Cabal")
                checkConfiguration()
                val base = project.basePath?.let { Path.of(it) } ?: throw ExecutionException("No project directory")
                val root = try {
                    CabalProject.find(base, base.resolve(directory))
                } catch (e: IOException) {
                    throw ExecutionException("Cannot open Cabal directory: $directory", e)
                } ?: throw ExecutionException("No cabal.project or .cabal file inside this project. Check the start directory.")
                val executable = HlsLocator.locate(project, "", listOf("cabal"))
                    ?: throw ExecutionException("Install cabal-install on PATH or via ghcup in the project environment")
                val line = createCommandLine(executable.exe, root)
                if (executable.fromGhcup) {
                    val descriptor = HlsLocator.descriptor(project)
                    val eel = EelProviderUtil.toEelApiBlocking(descriptor)
                    val env = runBlockingMaybeCancellable { eel.exec.fetchLoginShellEnvVariables() }
                    val separator = if (descriptor.osFamily == EelOsFamily.Windows) ";" else ":"
                    val bin = executable.targetPath.substringBeforeLast('/').substringBeforeLast('\\')
                    line.withEnvironment("PATH", listOfNotNull(bin, env["PATH"]).joinToString(separator))
                }
                filter = GhcFilter(root)
                addConsoleFilters(filter)
                val handler = KillableColoredProcessHandler(line)
                ProcessTerminatedListener.attach(handler)
                if (command == CabalCommand.REPL) project.service<CabalRepl>().attach(handler)
                return handler
            }
        }
}

private class CabalEditor : SettingsEditor<CabalRunConfiguration>() {
    private val command = JComboBox(CabalCommand.entries.toTypedArray())
    private val directory = JBTextField()
    private val target = JBTextField()
    private val arguments = JBTextField()

    override fun createEditor() = panel {
        row("Command:") { cell(command) }
        row("Start directory:") {
            cell(directory).align(AlignX.FILL)
                .comment("Relative to the IDE project. Leave blank to start at the project root.")
        }
        row("Target:") { cell(target).align(AlignX.FILL).comment("Optional component, e.g. exe:hello") }
        row("Arguments:") { cell(arguments).align(AlignX.FILL).comment("Quote arguments with spaces. Use -- before program arguments.") }
    }

    override fun resetEditorFrom(s: CabalRunConfiguration) {
        command.selectedItem = s.command
        directory.text = s.directory
        target.text = s.target
        arguments.text = s.arguments
    }

    override fun applyEditorTo(s: CabalRunConfiguration) {
        s.command = command.selectedItem as CabalCommand
        s.directory = directory.text.trim()
        s.target = target.text.trim()
        s.arguments = arguments.text
    }
}

internal class GhcHyperlink(private val file: VirtualFile, private val location: GhcLocation) : HyperlinkInfo {
    // Read the current document on click, not while filtering every console line.
    fun descriptor(project: Project): OpenFileDescriptor {
        val doc = FileDocumentManager.getInstance().getDocument(file)
        if (doc == null || location.line >= doc.lineCount) return OpenFileDescriptor(project, file)
        val start = doc.getLineStartOffset(location.line)
        val text = doc.charsSequence.subSequence(start, doc.getLineEndOffset(location.line))
        return OpenFileDescriptor(project, file, start + location.sourceOffset(text))
    }

    override fun navigate(project: Project) {
        if (file.isValid) descriptor(project).navigate(true)
    }
}

internal class GhcFilter(private val root: Path) : Filter {
    override fun applyFilter(line: String, entireLength: Int): Filter.Result? {
        val location = GhcLocation.parse(line) ?: return null
        val path = try {
            root.resolve(location.path).normalize()
        } catch (_: InvalidPathException) {
            return null
        }
        if (!path.startsWith(root)) return null
        val file = VirtualFileManager.getInstance().findFileByNioPath(path) ?: return null
        val offset = entireLength - line.length
        return Filter.Result(
            offset + location.range.first, offset + location.range.last + 1,
            GhcHyperlink(file, location),
        )
    }
}
