package com.dalae37.amazingant;

import java.awt.*;
import java.util.List;
import java.util.StringJoiner;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

import static com.dalae37.amazingant.Appearance.*;

final class ApplyDialog extends JDialog {
	private static final long serialVersionUID = 1L;
	final JButton apply = new JButton("백업 후 전환"), cancel = new JButton("취소");
	final JTextArea preview = new JTextArea();
	private boolean confirmed;

	ApplyDialog(Window owner, List<Project> selected) {
		super(owner, "프로젝트 적용", ModalityType.APPLICATION_MODAL);
		setDefaultCloseOperation(DISPOSE_ON_CLOSE);
		JPanel top = Bar(SURFACE, 16, 20);
		((BorderLayout)top.getLayout()).setVgap(8);
		top.add(Label("프로젝트 " + selected.size() + "개를 백업하고 현재 폴더를 Gradle로 전환합니다.", 15, INK, true),
				BorderLayout.NORTH);
		top.add(Label("아래 Ant 설정을 삭제하고 build.gradle과 settings.gradle을 생성합니다.", 13, INK, false));
		add(top, BorderLayout.NORTH);

		JPanel body = Bar(Color.WHITE, 16, 20);
		((BorderLayout)body.getLayout()).setVgap(8);
		preview.setEditable(false);
		preview.setMargin(new Insets(10, 12, 10, 12));
		preview.setLineWrap(true);
		preview.setRows(Math.min(14, Math.max(7, selected.size() * 6)));
		preview.setColumns(60);
		preview.getAccessibleContext().setAccessibleName("프로젝트별 백업 경로와 삭제할 Ant 설정");
		JScrollPane paths = new JScrollPane(preview);
		paths.setBorder(BorderFactory.createLineBorder(LINE));
		body.add(paths);
		body.add(Label("같은 이름의 백업이 있으면 _ant_1, _ant_2 순으로 번호를 붙입니다.", 13, MUTED, false),
				BorderLayout.SOUTH);
		add(body);

		Style(cancel, Color.WHITE);
		Style(apply, ACCENT);
		JPanel footer = Group(Box.createHorizontalGlue(), cancel, apply);
		footer.setBorder(new EmptyBorder(12, 20, 12, 20));
		add(footer, BorderLayout.SOUTH);
		apply.addActionListener(e -> {
			confirmed = true;
			dispose();
		});
		cancel.addActionListener(e -> dispose());
		getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke("ESCAPE"),
				JComponent.WHEN_IN_FOCUSED_WINDOW);
		pack();
		Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
		setSize(Math.min(screen.width - 40, 700), Math.min(screen.height - 65, getHeight()));
		setLocationRelativeTo(owner);
		Preview(selected);
	}

	private void Preview(List<Project> selected) {
		apply.setEnabled(false);
		preview.setText("백업 경로 확인 중…");
		new SwingWorker<String, Void>() {
			protected String doInBackground() {
				StringJoiner text = new StringJoiner("\n\n");
				for (Project p : selected) {
					text.add(p.name + "\n현재 폴더    " + p.root + "\nAnt 백업     " + AntBackup.Next(p)
							+ "\n삭제할 설정    " + String.join(", ", p.antFiles));
				}
				return text.toString();
			}

			protected void done() {
				try {
					preview.setText(get());
					preview.setCaretPosition(0);
					apply.setEnabled(true);
				} catch (Exception e) {
					preview.setText("백업 경로 확인 실패  " + Safe.Error(e));
				}
			}
		}.execute();
	}

	boolean Confirm() {
		setVisible(true);
		return confirmed;
	}
}
