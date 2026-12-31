/*
 * This file is part of Sys-O-Mat.
 *
 * Sys-O-Mat is free software: you can redistribute it and/or modify it
 * under the terms of the European Union Public Licence (EUPL) v1.2.
 * You may obtain a copy of the Licence at
 * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * SPDX-License-Identifier: EUPL-1.2
 */
package pub.source.sysomat.ui;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import javax.accessibility.Accessible;
import javax.accessibility.AccessibleContext;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;

/**
 * Project tree of GUI-4. The tree contains independently editable documents
 * grouped by component kind. Selecting a leaf notifies the owner, which
 * shows that document in the existing source editor. New and Open create a
 * new project document; they do not install an operating-system component.
 */
final class ProjectTreePanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final Color INSTALLED_GREEN = new Color(0x00, 0x88, 0x00);

    private final AppModel appModel;
    private final ProjectModel projectModel;
    private final DefaultMutableTreeNode root = new DefaultMutableTreeNode();
    private final DefaultTreeModel treeModel = new DefaultTreeModel(root);
    private final JTree tree = new ModuleTree(treeModel);
    private final Map<ProjectModel.Kind, DefaultMutableTreeNode> categories =
            new EnumMap<>(ProjectModel.Kind.class);
    private final JLabel kindLabel = new JLabel();
    private final JLabel hintLabel = new JLabel();
    private final JComboBox<String> kindBox = new JComboBox<>();
    private final JButton newButton = new JButton();
    private final JButton openButton = new JButton();
    private final JButton renameButton = new JButton();
    private final JButton deleteButton = new JButton();
    private Consumer<ProjectModel.Document> selectionHandler = document -> { };
    private boolean adjusting;

    /**
     * Creates the project tree.
     *
     * @param appModel application messages and theme, not {@code null}
     * @param projectModel project whose documents are displayed, not {@code null}
     */
    ProjectTreePanel(AppModel appModel, ProjectModel projectModel) {
        if (appModel == null || projectModel == null) {
            throw new IllegalArgumentException("models must not be null");
        }
        this.appModel = appModel;
        this.projectModel = projectModel;
        setLayout(new BorderLayout(4, 4));
        // Increased from 280 to 320 to accommodate wider font metrics
        // on macOS (issue #122). The test expects 260-320px.
        setPreferredSize(new Dimension(320, 400));
        buildContent();
        applyTexts();
    }

    private Messages messages() {
        return appModel.getMessages();
    }

    private void buildContent() {
        tree.setRootVisible(true);
        tree.setShowsRootHandles(true);
        tree.setCellRenderer(new ModuleTreeCellRenderer());
        ToolTipManager.sharedInstance().registerComponent(tree);
        tree.getSelectionModel().setSelectionMode(
                javax.swing.tree.TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.addTreeSelectionListener(event -> selectionChanged());
        add(new JScrollPane(tree), BorderLayout.CENTER);

        JPanel controls = new JPanel(new GridLayout(0, 1, 3, 3));
        controls.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        controls.add(kindLabel);
        controls.add(kindBox);
        controls.add(newButton);
        controls.add(openButton);
        controls.add(renameButton);
        controls.add(deleteButton);
        add(controls, BorderLayout.NORTH);
        hintLabel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        add(hintLabel, BorderLayout.SOUTH);

        kindLabel.setLabelFor(kindBox);
        newButton.addActionListener(event -> showNewDocumentDialog());
        openButton.addActionListener(event -> chooseDocument());
        renameButton.addActionListener(event -> renameSelectedDocument());
        deleteButton.addActionListener(event -> deleteSelectedDocument());
    }

    /**
     * Sets the callback invoked after a document leaf is selected.
     *
     * @param handler callback, not {@code null}
     */
    void setSelectionHandler(Consumer<ProjectModel.Document> handler) {
        if (handler == null) {
            throw new IllegalArgumentException("handler must not be null");
        }
        selectionHandler = handler;
    }

    /** Re-reads all visible strings and rebuilds the localized tree. */
    void applyTexts() {
        ProjectModel.Kind selectedKind = selectedKind();
        adjusting = true;
        try {
            root.setUserObject(messages().get("project.root"));
            kindLabel.setText(messages().get("project.kind"));
            hintLabel.setText(messages().get("project.hint"));
            newButton.setText(messages().get("project.new"));
            openButton.setText(messages().get("project.open"));
            renameButton.setText(messages().get("project.rename"));
            deleteButton.setText(messages().get("project.delete"));
            renameButton.setToolTipText(messages().get("project.rename.title"));
            deleteButton.setToolTipText(messages().get("project.delete.title"));
            kindBox.removeAllItems();
            for (ProjectModel.Kind kind : ProjectModel.Kind.values()) {
                kindBox.addItem(messages().get(kindKey(kind)));
            }
            kindBox.setSelectedIndex(selectedKind.ordinal());
        } finally {
            adjusting = false;
        }
        rebuild();
    }

    /** Rebuilds category nodes and sorts document leaves by display name. */
    final void rebuild() {
        ProjectModel.Document selected = projectModel.getSelected();
        adjusting = true;
        try {
            root.removeAllChildren();
            categories.clear();
            for (ProjectModel.Kind kind : ProjectModel.Kind.values()) {
                DefaultMutableTreeNode category = new DefaultMutableTreeNode(
                        messages().get(kindKey(kind)));
                categories.put(kind, category);
                root.add(category);
                List<ProjectModel.Document> documents = new ArrayList<>();
                for (ProjectModel.Document document : projectModel.getDocuments()) {
                    if (document.getKind() == kind) {
                        documents.add(document);
                    }
                }
                documents.sort(Comparator.comparing(ProjectModel.Document::getName,
                        String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(ProjectModel.Document::getName));
                for (ProjectModel.Document document : documents) {
                    category.add(new DefaultMutableTreeNode(document));
                }
            }
            treeModel.reload();
            for (int row = 0; row < tree.getRowCount(); row++) {
                tree.expandRow(row);
            }
            selectNode(selected);
        } finally {
            adjusting = false;
        }
        updateDocumentButtons();
    }

    private void selectNode(ProjectModel.Document selected) {
        for (DefaultMutableTreeNode category : categories.values()) {
            for (int index = 0; index < category.getChildCount(); index++) {
                DefaultMutableTreeNode node =
                        (DefaultMutableTreeNode) category.getChildAt(index);
                if (node.getUserObject() == selected) {
                    tree.setSelectionPath(new TreePath(node.getPath()));
                    return;
                }
            }
        }
        tree.setSelectionPath(new TreePath(root.getPath()));
    }

    private void selectionChanged() {
        if (adjusting) {
            return;
        }
        Object component = tree.getLastSelectedPathComponent();
        if (!(component instanceof DefaultMutableTreeNode)) {
            return;
        }
        DefaultMutableTreeNode node = (DefaultMutableTreeNode) component;
        Object value = node.getUserObject();
        syncBoxesToNode(node);
        if (value instanceof ProjectModel.Document) {
            ProjectModel.Document document = (ProjectModel.Document) value;
            projectModel.select(document);
            selectionHandler.accept(document);
        }
        updateDocumentButtons();
    }

    /** Enables document actions only for an editable, non-active document. */
    private void updateDocumentButtons() {
        ProjectModel.Document selected = projectModel.getSelected();
        boolean editable = selected != null && selected.isEditable();
        renameButton.setEnabled(editable);
        deleteButton.setEnabled(appModel.canDeleteDocument(selected));
        if (selected != null && !appModel.canDeleteDocument(selected)) {
            String key = projectModel.getDocuments().size() <= 1
                    ? "project.delete.last" : "project.delete.installed";
            deleteButton.setToolTipText(messages().get(key));
        } else {
            deleteButton.setToolTipText(messages().get("project.delete.title"));
        }
    }

    /**
     * Makes the kind box follow the tree selection so that "New document"
     * creates a document of the selected component kind. The source
     * language is requested only when the new-document dialog is opened.
     *
     * @param node the selected tree node, not {@code null}
     */
    private void syncBoxesToNode(DefaultMutableTreeNode node) {
        adjusting = true;
        try {
            ProjectModel.Kind kind = kindOf(node);
            if (kind != null) {
                kindBox.setSelectedIndex(kind.ordinal());
            }
        } finally {
            adjusting = false;
        }
    }

    /** @return the kind of the category node or of the node's category */
    private ProjectModel.Kind kindOf(DefaultMutableTreeNode node) {
        DefaultMutableTreeNode current = node;
        while (current != null) {
            for (Map.Entry<ProjectModel.Kind, DefaultMutableTreeNode> entry
                    : categories.entrySet()) {
                if (entry.getValue() == current) {
                    return entry.getKey();
                }
            }
            current = (DefaultMutableTreeNode) current.getParent();
        }
        return null;
    }

    /** Renames the selected editable document through a localized dialog. */
    private void renameSelectedDocument() {
        ProjectModel.Document selected = projectModel.getSelected();
        if (selected == null || !selected.isEditable()) {
            return;
        }
        Object choice = DialogSupport.showInputDialog(this,
                messages().get("project.rename.message"),
                messages().get("project.rename.title"),
                JOptionPane.QUESTION_MESSAGE, null, null, selected.getName(),
                messages());
        String name = choice == null ? null : choice.toString();
        if (name == null || name.isBlank() || name.equals(selected.getName())) {
            return;
        }
        try {
            appModel.renameDocument(selected, name);
            rebuild();
            selectionHandler.accept(selected);
        } catch (RuntimeException e) {
            showDocumentError(messages().get("project.rename.title"),
                    messages().get("project.rename.failed"));
        }
    }

    /** Deletes the selected document after an explicit confirmation. */
    private void deleteSelectedDocument() {
        ProjectModel.Document selected = projectModel.getSelected();
        if (selected == null || !selected.isEditable()) {
            return;
        }
        if (!appModel.canDeleteDocument(selected)) {
            String key = projectModel.getDocuments().size() <= 1
                    ? "project.delete.last" : "project.delete.installed";
            DialogSupport.showMessageDialog(this, messages().get(key),
                    messages().get("project.delete.title"),
                    JOptionPane.WARNING_MESSAGE, messages());
            return;
        }
        int choice = DialogSupport.showConfirmDialog(this,
                messages().get("project.delete.message", selected.getName()),
                messages().get("project.delete.title"),
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE,
                messages());
        if (choice != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            appModel.deleteDocument(selected);
            rebuild();
            selectionHandler.accept(projectModel.getSelected());
        } catch (RuntimeException e) {
            showDocumentError(messages().get("project.delete.title"),
                    messages().get("project.delete.failed"));
        }
    }

    private void showDocumentError(String title, String detail) {
        DialogSupport.showMessageDialog(this, String.valueOf(detail), title,
                JOptionPane.ERROR_MESSAGE, messages());
    }

    /** Opens the language choice for a new document. */
    private void showNewDocumentDialog() {
        String assembler = messages().get("editor.language.assembler");
        String sysc = messages().get("editor.language.sysc");
        ProgramEditorModel.Language initial = defaultLanguage();
        Object choice = DialogSupport.showInputDialog(this,
                messages().get("project.new.language.message"),
                messages().get("project.new.language.title"),
                JOptionPane.QUESTION_MESSAGE, null,
                new String[] {assembler, sysc},
                initial == ProgramEditorModel.Language.SYSC ? sysc : assembler,
                messages());
        if (assembler.equals(choice)) {
            newDocument(ProgramEditorModel.Language.ASSEMBLER);
        } else if (sysc.equals(choice)) {
            newDocument(ProgramEditorModel.Language.SYSC);
        }
    }

    /**
     * Creates and selects a new document with the default language of the
     * current selection. This headless entry point is used by model tests;
     * the button uses {@link #showNewDocumentDialog()} instead.
     *
     * @return the new document
     */
    ProjectModel.Document newDocument() {
        return newDocument(defaultLanguage());
    }

    /**
     * Creates and selects a new document of the chosen component kind and
     * source language.
     *
     * @param language source language, not {@code null}
     * @return the new document
     */
    ProjectModel.Document newDocument(
            ProgramEditorModel.Language language) {
        if (language == null) {
            throw new IllegalArgumentException("language must not be null");
        }
        ProjectModel.Kind kind = selectedKind();
        ProjectModel.Document document = projectModel.addDocument(
                uniqueName(kind), kind, language, template(kind, language));
        projectModel.select(document);
        rebuild();
        selectionHandler.accept(document);
        return document;
    }

    private ProgramEditorModel.Language defaultLanguage() {
        ProjectModel.Document selected = projectModel.getSelected();
        if (selected != null && selected.isEditable()) {
            return selected.getModel().getLanguage();
        }
        return selectedKind() == ProjectModel.Kind.PROGRAM
                ? ProgramEditorModel.Language.ASSEMBLER
                : ProgramEditorModel.Language.SYSC;
    }

    private static String template(ProjectModel.Kind kind,
            ProgramEditorModel.Language language) {
        if (language == ProgramEditorModel.Language.SYSC) {
            switch (kind) {
                case SCHEDULER:
                    return "__kernel int sched_pick(int current, int* ready, int n) {\n"
                            + "    return current;\n}\n";
                case PAGE_REPLACEMENT:
                    return "__kernel int page_victim(int n, int* page, "
                            + "int* loaded_at, int* last_access, int* accessed) {\n"
                            + "    return 0;\n}\n";
                case TRAP_HANDLER:
                    return "__interrupt(14) void onFault() {\n    return;\n}\n";
                case PROGRAM:
                    break;
                default:
                    throw new IllegalArgumentException("unknown kind: " + kind);
            }
        }
        if (kind == ProjectModel.Kind.TRAP_HANDLER) {
            return "section .text\norg 0xE0000000\n"
                    + TrapModuleInstaller.ASSEMBLER_PREFIX
                    + "14:\n    add esp, 4\n    iret\n";
        }
        ProgramEditorModel template = new ProgramEditorModel();
        template.newProgram(language);
        return template.getSource();
    }

    private String uniqueName(ProjectModel.Kind kind) {
        String base = messages().get(documentKey(kind));
        int number = 1;
        String candidate;
        do {
            candidate = base + " " + number++;
        } while (containsName(candidate));
        return candidate;
    }

    private boolean containsName(String name) {
        for (ProjectModel.Document document : projectModel.getDocuments()) {
            if (document.getName().equals(name)) {
                return true;
            }
        }
        return false;
    }

    private void chooseDocument() {
        JFileChooser chooser = new JFileChooser();
        DialogSupport.configureFileChooser(chooser, messages(),
                JFileChooser.OPEN_DIALOG);
        chooser.setDialogTitle(messages().get("project.open.title"));
        chooser.setFileFilter(new FileNameExtensionFilter(
                messages().get("editor.filter.source"), "asm", "sysc"));
        chooser.setCurrentDirectory(
                appModel.getFileDialogModel().getOpenDirectory());
        if (DialogSupport.showOpenDialog(chooser,
                SwingUtilities.getWindowAncestor(this), messages())
                != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            File file = chooser.getSelectedFile();
            open(file);
            appModel.getFileDialogModel().rememberOpenedFile(file);
        } catch (IOException | RuntimeException e) {
            String detail = ExceptionMessages.describe(e, messages());
            DialogSupport.showMessageDialog(
                    SwingUtilities.getWindowAncestor(this), detail,
                    messages().get("project.open.failed.title"),
                    JOptionPane.ERROR_MESSAGE, messages());
        }
    }

    /**
     * Loads a UTF-8 source file as a new project document.
     *
     * @param file source file, not {@code null}
     * @return the new document
     * @throws IOException if the file cannot be read
     */
    ProjectModel.Document open(File file) throws IOException {
        if (file == null) {
            throw new IllegalArgumentException("file must not be null");
        }
        String source = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        ProgramEditorModel.Language language = languageFor(file);
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }
        if (name.isEmpty()) {
            name = messages().get(documentKey(selectedKind()));
        }
        ProjectModel.Document document = projectModel.addDocument(name,
                selectedKind(), language, source);
        projectModel.select(document);
        rebuild();
        selectionHandler.accept(document);
        return document;
    }

    private ProgramEditorModel.Language languageFor(File file) {
        String name = file.getName().toLowerCase(Locale.ROOT);
        if (name.endsWith(".sysc")) {
            return ProgramEditorModel.Language.SYSC;
        }
        if (name.endsWith(".asm")) {
            return ProgramEditorModel.Language.ASSEMBLER;
        }
        return defaultLanguage();
    }

    private ProjectModel.Kind selectedKind() {
        int index = kindBox.getSelectedIndex();
        ProjectModel.Kind[] kinds = ProjectModel.Kind.values();
        return index < 0 || index >= kinds.length ? ProjectModel.Kind.PROGRAM
                : kinds[index];
    }

    private static String kindKey(ProjectModel.Kind kind) {
        switch (kind) {
            case PROGRAM:
                return "project.kind.program";
            case SCHEDULER:
                return "project.kind.scheduler";
            case PAGE_REPLACEMENT:
                return "project.kind.pageReplacement";
            case TRAP_HANDLER:
                return "project.kind.trapHandler";
            default:
                throw new IllegalArgumentException("unknown kind: " + kind);
        }
    }

    private static String documentKey(ProjectModel.Kind kind) {
        switch (kind) {
            case PROGRAM:
                return "project.document.program";
            case SCHEDULER:
                return "project.document.scheduler";
            case PAGE_REPLACEMENT:
                return "project.document.pageReplacement";
            case TRAP_HANDLER:
                return "project.document.trapHandler";
            default:
                throw new IllegalArgumentException("unknown kind: " + kind);
        }
    }

    /** Tree whose accessible rows expose the localized installation state. */
    private final class ModuleTree extends JTree {

        private static final long serialVersionUID = 1L;

        private AccessibleContext accessibleContext;

        ModuleTree(DefaultTreeModel model) {
            super(model);
        }

        @Override
        public AccessibleContext getAccessibleContext() {
            if (accessibleContext == null) {
                accessibleContext = new ModuleAccessibleTree();
            }
            return accessibleContext;
        }

        /** Adds the installation description to each accessible document row. */
        private final class ModuleAccessibleTree extends JTree.AccessibleJTree {

            ModuleAccessibleTree() {
                super();
            }

            @Override
            public Accessible getAccessibleChild(int index) {
                Accessible child = super.getAccessibleChild(index);
                if (child != null) {
                    TreePath path = ModuleTree.this.getPathForRow(index);
                    Object value = path == null ? treeModel.getRoot()
                            : path.getLastPathComponent();
                    decorate(child, value);
                }
                return child;
            }

            private void decorate(Accessible accessible, Object value) {
                String description = null;
                if (value instanceof DefaultMutableTreeNode) {
                    Object userObject = ((DefaultMutableTreeNode) value)
                            .getUserObject();
                    if (userObject instanceof ProjectModel.Document) {
                        ProjectModel.Document document =
                                (ProjectModel.Document) userObject;
                        if (appModel.isModuleInstalled(document)) {
                            description = messages().get(
                                    "project.module.installed",
                                    document.getName());
                        }
                    }
                }
                AccessibleContext context = accessible.getAccessibleContext();
                if (context == null) {
                    return;
                }
                context.setAccessibleDescription(description);
                if (!(value instanceof DefaultMutableTreeNode)) {
                    return;
                }
                DefaultMutableTreeNode node = (DefaultMutableTreeNode) value;
                int count = Math.min(context.getAccessibleChildrenCount(),
                        node.getChildCount());
                for (int index = 0; index < count; index++) {
                    Accessible child = context.getAccessibleChild(index);
                    if (child != null) {
                        decorate(child, node.getChildAt(index));
                    }
                }
            }
        }
    }

    /** Replaces the leading document icon of installed modules with a check. */
    private final class ModuleTreeCellRenderer extends DefaultTreeCellRenderer {

        private static final long serialVersionUID = 1L;

        private final Icon installedIcon = new InstalledCheckIcon();

        ModuleTreeCellRenderer() {
            setHorizontalTextPosition(SwingConstants.TRAILING);
        }

        @Override
        public Component getTreeCellRendererComponent(JTree source,
                Object value, boolean selected, boolean expanded,
                boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(source, value, selected,
                    expanded, leaf, row, hasFocus);
            ProjectModel.Document document = null;
            if (value instanceof DefaultMutableTreeNode) {
                Object userObject = ((DefaultMutableTreeNode) value)
                        .getUserObject();
                if (userObject instanceof ProjectModel.Document) {
                    document = (ProjectModel.Document) userObject;
                }
            }
            boolean installed = appModel.isModuleInstalled(document);
            if (installed) {
                setIcon(installedIcon);
            }
            String tooltip = installed ? messages().get(
                    "project.module.installed", document.getName()) : null;
            setToolTipText(tooltip);
            getAccessibleContext().setAccessibleDescription(tooltip);
            return this;
        }
    }

    /** Green check sized like the standard tree document icon. */
    private static final class InstalledCheckIcon implements Icon {

        private static final int SIZE = 16;

        @Override
        public int getIconWidth() {
            return SIZE;
        }

        @Override
        public int getIconHeight() {
            return SIZE;
        }

        @Override
        public void paintIcon(Component component, Graphics graphics,
                int x, int y) {
            Graphics2D copy = (Graphics2D) graphics.create();
            try {
                copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                        RenderingHints.VALUE_ANTIALIAS_ON);
                copy.setColor(INSTALLED_GREEN);
                copy.setStroke(new BasicStroke(2.0f, BasicStroke.CAP_ROUND,
                        BasicStroke.JOIN_ROUND));
                copy.drawLine(x + 3, y + 8, x + 7, y + 12);
                copy.drawLine(x + 7, y + 12, x + 13, y + 4);
            } finally {
                copy.dispose();
            }
        }
    }

    /** @return tree component for focused Swing tests */
    JTree getTree() {
        return tree;
    }
}
