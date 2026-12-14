package com.saule.lang.test

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import javax.swing.JComponent
import javax.swing.JPanel

/** The form shown in Run/Debug Configurations for a Saule Test configuration. */
class SauleTestSettingsEditor(project: Project) : SettingsEditor<SauleTestConfiguration>() {

    private val target = TextFieldWithBrowseButton()
    private val testName = JBTextField()
    private val updateSnapshots = JBCheckBox("Update snapshots")
    private val workingDirectory = TextFieldWithBrowseButton()
    private val exePath = TextFieldWithBrowseButton()

    private val panel: JPanel

    init {
        target.addBrowseFolderListener(
            "Tests",
            "A .sau file or a folder of tests (empty: the project's tests)",
            project,
            FileChooserDescriptorFactory.createSingleFileOrFolderDescriptor(),
        )
        workingDirectory.addBrowseFolderListener(
            "Working Directory",
            "Folder to run from (empty: the project that holds the tests)",
            project,
            FileChooserDescriptorFactory.createSingleFolderDescriptor(),
        )
        exePath.addBrowseFolderListener(
            "Saule Executable",
            "Optional: path to the 'saule' binary (found automatically when empty)",
            project,
            FileChooserDescriptorFactory.createSingleFileDescriptor(),
        )
        testName.emptyText.text = "All tests"

        panel = FormBuilder.createFormBuilder()
            .addLabeledComponent("File or folder (empty = project):", target)
            .addLabeledComponent("Test or group:", testName)
            .addComponent(updateSnapshots)
            .addLabeledComponent("Working directory:", workingDirectory)
            .addLabeledComponent("Saule executable (optional):", exePath)
            .addComponentFillVertically(JPanel(), 0)
            .panel
    }

    override fun resetEditorFrom(s: SauleTestConfiguration) {
        target.text = s.target
        testName.text = s.testName
        updateSnapshots.isSelected = s.updateSnapshots
        workingDirectory.text = s.workingDirectory
        exePath.text = s.exePath
    }

    override fun applyEditorTo(s: SauleTestConfiguration) {
        s.target = target.text.trim()
        s.testName = testName.text.trim()
        s.updateSnapshots = updateSnapshots.isSelected
        s.workingDirectory = workingDirectory.text.trim()
        s.exePath = exePath.text.trim()
    }

    override fun createEditor(): JComponent = panel
}
