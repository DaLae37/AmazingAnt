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
		int changes = selected.stream().mapToInt(p -> p.charset.changes.size()).sum();
		int jars = selected.stream().mapToInt(p -> p.eclipse.copies.size()).sum();
		boolean eclipse = selected.stream().anyMatch(p -> !p.eclipseFiles.isEmpty());
		boolean tasks = selected.stream().anyMatch(p -> !p.factory.jars.isEmpty() || !p.launch.Summary().isEmpty());
		StringJoiner actions = new StringJoiner("  ·  ");
		if (jars > 0) {
			actions.add("외부 JAR " + jars + "개를 lib에 복사");
		}
		if (changes > 0) {
			actions.add("Java 소스 " + changes + "개 인코딩 변환");
		}
		actions.add(actions.length() > 0 ? "Ant 설정을 Gradle 설정으로 교체" : "아래 Ant 설정을 삭제하고 build.gradle과 settings.gradle을 생성합니다.");
		top.add(Label(actions.toString(), 13, INK, false));
		if (selected.stream().anyMatch(p -> p.skipped)) {
			top.add(Label("검증 안 함  ·  빌드 성공 여부와 JAR 일치 여부를 확인하지 않았습니다.", 14,
					new Color(174, 60, 35), true), BorderLayout.SOUTH);
			apply.setText("검증 없이 백업 후 전환");
		}
		add(top, BorderLayout.NORTH);

		JPanel body = Bar(Color.WHITE, 16, 20);
		((BorderLayout)body.getLayout()).setVgap(8);
		preview.setEditable(false);
		preview.setMargin(new Insets(10, 12, 10, 12));
		preview.setLineWrap(true);
		preview.setRows(Math.min(14, selected.size() * 7 + (eclipse ? 1 : 0) + (tasks ? 4 : 0)
				+ (changes == 0 ? 0 : 2 + changes) + (jars == 0 ? 0 : 2 + jars * 2)));
		preview.setColumns(60);
		preview.getAccessibleContext().setAccessibleName("프로젝트별 백업 경로, 삭제할 Ant 및 Eclipse 설정, 외부 JAR, 프로세서, 실행 작업과 변환할 소스");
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
					StringJoiner lines = new StringJoiner("\n");
					lines.add(p.name).add("현재 폴더    " + p.root).add("Ant 백업     " + AntBackup.Next(p))
							.add("삭제할 Ant 설정    " + String.join(", ", p.antFiles));
					if (!p.eclipseFiles.isEmpty()) {
						lines.add("백업 후 현재 폴더에서 삭제할 Eclipse 설정    " + String.join(", ", p.eclipseFiles));
					}
					if (!p.eclipse.copies.isEmpty()) {
						lines.add("복사할 외부 JAR    " + p.eclipse.copies.size() + "개");
						p.eclipse.copies.forEach((name, file) -> lines.add(file + "  →  " + name));
					}
					if (!p.factory.jars.isEmpty()) {
						lines.add("Gradle 컴파일 시 실행할 프로세서    " + String.join(", ", p.factory.jars));
					}
					String launch = p.launch.Summary();
					if (!launch.isEmpty()) {
						lines.add("적용 후 직접 실행할 Gradle 작업 (자동 실행 안 함)").add(Safe.Redact(launch));
					}
					if (!p.charset.details.isEmpty()) {
						lines.add("변환할 소스    " + p.charset.changes.size() + "개").add(String.join("\n", p.charset.details));
					}
					text.add(lines.toString());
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
