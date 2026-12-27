package com.dalae37.amazingant;

import java.awt.*;
import java.io.File;
import java.nio.file.Path;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

final class DirectoryDialog extends JDialog {
	private static final long serialVersionUID = 1L;
	final JFileChooser picker;
	final JButton confirm = new JButton("확인"), cancel = new JButton("취소");
	private final JTextField preview = new JTextField();
	private transient Path result;

	static Path Select(Window owner, String title, String initial) {
		File start = new File(initial.isEmpty() ? System.getProperty("user.dir") : initial);
		return new DirectoryDialog(owner, title, start.isDirectory() ? start : null).Choose();
	}

	DirectoryDialog(Window owner, String title, File initial) {
		super(owner, title, ModalityType.APPLICATION_MODAL);
		setDefaultCloseOperation(DISPOSE_ON_CLOSE);
		picker = new JFileChooser(initial);
		picker.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
		picker.setMultiSelectionEnabled(false);
		picker.setAcceptAllFileFilterUsed(false);
		picker.setFileFilter(new javax.swing.filechooser.FileFilter() {
			public boolean accept(File file) { return file.isDirectory(); }
			public String getDescription() { return "디렉터리"; }
		});
		picker.setControlButtonsAreShown(false);
		picker.addPropertyChangeListener(JFileChooser.DIRECTORY_CHANGED_PROPERTY, e -> {
			picker.setSelectedFile(null);
			Preview();
		});
		picker.addPropertyChangeListener(JFileChooser.SELECTED_FILE_CHANGED_PROPERTY, e -> Preview());
		picker.addActionListener(e -> {
			if (JFileChooser.CANCEL_SELECTION.equals(e.getActionCommand())) {
				dispose();
			} else if (JFileChooser.APPROVE_SELECTION.equals(e.getActionCommand())) {
				Confirm();
			}
		});
		preview.setEditable(false);
		preview.setColumns(28);
		preview.setBorder(new EmptyBorder(6, 8, 6, 8));
		preview.getAccessibleContext().setAccessibleName("선택할 디렉터리");
		Appearance.Style(cancel, Color.WHITE);
		Appearance.Style(confirm, Appearance.ACCENT);
		cancel.addActionListener(e -> dispose());
		confirm.addActionListener(e -> Confirm());
		JPanel footer = Appearance.Bar(Appearance.SURFACE, 12, 14);
		footer.add(Appearance.Label("선택 경로", 13, Appearance.INK, true), BorderLayout.WEST);
		footer.add(preview, BorderLayout.CENTER);
		footer.add(Appearance.Group(cancel, confirm), BorderLayout.EAST);
		add(picker, BorderLayout.CENTER);
		add(footer, BorderLayout.SOUTH);
		getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke("ESCAPE"),
				JComponent.WHEN_IN_FOCUSED_WINDOW);
		Preview();
		pack();
		getRootPane().setDefaultButton(confirm);
		Dimension screen = getToolkit().getScreenSize();
		setSize(Math.min(screen.width - 40, Math.max(810, getWidth())), Math.min(screen.height - 80, Math.max(500, getHeight())));
		setLocationRelativeTo(owner);
	}

	// 하위 폴더를 따로 선택하지 않으면 현재 열어 둔 폴더를 사용
	private File Directory() {
		File selected = picker.getSelectedFile();
		return selected != null && selected.isDirectory() ? selected : picker.getCurrentDirectory();
	}

	private void Preview() {
		File dir = Directory();
		preview.setText(dir == null ? "" : dir.getAbsolutePath());
		preview.setToolTipText(preview.getText());
		preview.setCaretPosition(preview.getText().length());
		confirm.setEnabled(dir != null && dir.isDirectory());
	}

	private void Confirm() {
		File dir = Directory();
		if (dir != null && dir.isDirectory()) {
			result = dir.toPath().toAbsolutePath().normalize();
			dispose();
		}
	}

	Path Choose() {
		setVisible(true);
		return result;
	}
}
