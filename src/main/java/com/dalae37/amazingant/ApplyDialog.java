package com.dalae37.amazingant;

import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.*;

import static com.dalae37.amazingant.Appearance.*;

final class ApplyDialog extends JDialog {
	private static final long serialVersionUID = 1L;
	private static final Color WARNING = new Color(174, 60, 35);
	final JButton apply = new JButton("백업 후 전환"), cancel = new JButton("취소");
	final JTextArea preview = new JTextArea();
	final JCheckBox consent = new JCheckBox("위 사유와 백업 경로를 확인했으며 검증되지 않은 상태로 강제 전환하는 데 동의합니다.");
	final CleanTree choices;
	private transient Map<Project, Set<String>> selections = Collections.emptyMap();
	private final boolean forced, clean;
	private boolean confirmed, loaded;

	ApplyDialog(Window owner, List<Project> selected, boolean forced) {
		super(owner, forced ? "강제 전환 확인" : "프로젝트 적용", ModalityType.APPLICATION_MODAL);
		this.forced = forced;
		clean = selected.stream().anyMatch(p -> p.clean != null);
		choices = clean ? new CleanTree(() -> consent.setSelected(false)) : null;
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
		actions.add(clean ? "build.xml을 삭제하고 Gradle 설정을 생성합니다."
				: actions.length() > 0 ? "Ant 설정을 Gradle 설정으로 교체" : "아래 Ant 설정을 삭제하고 build.gradle과 settings.gradle을 생성합니다.");
		top.add(Label(actions.toString(), 13, INK, false));
		if (forced) {
			top.add(Label("강제 전환 후 빌드가 실패하거나 실행 결과가 달라질 수 있습니다. 검증 실패·생략 기록은 유지됩니다.",
					14, WARNING, true), BorderLayout.SOUTH);
			apply.setText("백업 후 강제 전환");
		} else if (clean) {
			top.add(Label("Clean Project  ·  프로그램 실행은 검증하지 않습니다. 파일을 쓰는 작업을 중지하고 삭제 목록을 확인하세요.",
					14, WARNING, true), BorderLayout.SOUTH);
			consent.setText("백업 경로와 삭제 목록을 확인했으며 체크한 항목만 삭제하는 데 동의합니다. 개별 선택 항목은 폴더 선택에서 제외됩니다.");
			apply.setText("백업 후 전환 및 정리");
		} else if (selected.stream().anyMatch(p -> p.skipped)) {
			top.add(Label("검증 안 함  ·  빌드 성공 여부와 JAR 일치 여부를 확인하지 않았습니다.", 14,
					WARNING, true), BorderLayout.SOUTH);
			apply.setText("검증 없이 백업 후 전환");
		}
		add(top, BorderLayout.NORTH);

		JPanel body = Bar(Color.WHITE, 16, 20);
		((BorderLayout)body.getLayout()).setVgap(8);
		preview.setEditable(false);
		preview.setMargin(new Insets(10, 12, 10, 12));
		preview.setLineWrap(true);
		preview.setRows(clean ? 5 : Math.min(14, selected.size() * 7 + (forced ? 5 : 0) + (eclipse ? 1 : 0) + (tasks ? 4 : 0)
				+ (changes == 0 ? 0 : 2 + changes) + (jars == 0 ? 0 : 2 + jars * 2)));
		preview.setColumns(60);
		preview.getAccessibleContext().setAccessibleName("프로젝트별 백업 경로, 삭제할 파일과 폴더, 외부 JAR, 프로세서, 실행 작업과 변환할 소스");
		JScrollPane paths = new JScrollPane(preview);
		paths.setBorder(BorderFactory.createLineBorder(LINE));
		if (clean) {
			body.add(choices);
			body.add(paths, BorderLayout.SOUTH);
		} else {
			body.add(paths);
			body.add(Label("같은 이름의 백업이 있으면 _ant_1, _ant_2 순으로 번호를 붙입니다.", 13, MUTED, false),
					BorderLayout.SOUTH);
		}
		add(body);

		Style(cancel, Color.WHITE);
		Style(apply, forced || clean ? WARNING : ACCENT);
		JPanel footer = Bar(SURFACE, 12, 20);
		if (forced || clean) {
			((BorderLayout)footer.getLayout()).setVgap(10);
			consent.setOpaque(false);
			consent.setForeground(INK);
			consent.setEnabled(false);
			consent.addItemListener(e -> apply.setEnabled(loaded && consent.isSelected()));
			footer.add(consent, BorderLayout.NORTH);
		}
		footer.add(Group(Box.createHorizontalGlue(), cancel, apply));
		add(footer, BorderLayout.SOUTH);
		apply.addActionListener(e -> {
			if (!loaded || (forced || clean) && !consent.isSelected()) {
				return;
			}
			if (clean) {
				selections = choices.Selections();
			}
			confirmed = true;
			dispose();
		});
		cancel.addActionListener(e -> dispose());
		getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke("ESCAPE"),
				JComponent.WHEN_IN_FOCUSED_WINDOW);
		pack();
		Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
		setSize(Math.min(screen.width - 40, clean ? 850 : 700), Math.min(screen.height - 65, getHeight()));
		setLocationRelativeTo(owner);
		Preview(selected);
	}

	private void Preview(List<Project> selected) {
		apply.setEnabled(false);
		preview.setText("백업 경로 확인 중…");
		new SwingWorker<String, Void>() {
			private CleanTree.Model model;

			protected String doInBackground() {
				if (clean) {
					model = new CleanTree.Model(selected);
				}
				StringJoiner text = new StringJoiner("\n\n");
				for (Project p : selected) {
					StringJoiner lines = new StringJoiner("\n");
					lines.add(p.name);
					if (forced) {
						lines.add("검증 상태    " + p.Status() + "  ·  Ant " + p.ant + "  ·  Gradle " + p.gradle);
						if (!p.reason.isEmpty()) {
							lines.add("강제 전환 사유    " + Safe.Redact(p.reason));
						}
					}
					if (!p.warnings.isEmpty()) {
						lines.add(Safe.Redact(p.Warning()));
					}
					lines.add("현재 폴더    " + p.root).add("Ant 백업     " + AntBackup.Next(p));
					if (!clean) {
						lines.add("삭제할 Ant 설정    " + String.join(", ", p.antFiles));
					}
					if (!clean && !p.eclipseFiles.isEmpty()) {
						lines.add("백업 후 현재 폴더에서 삭제할 Eclipse 설정    " + String.join(", ", p.eclipseFiles));
					}
					p.notes.stream().filter(note -> note.startsWith("형상관리 정보 또는 캐시 유지")).forEach(lines::add);
					if (!p.eclipse.copies.isEmpty()) {
						lines.add("복사할 외부 JAR    " + p.eclipse.copies.size() + "개");
						p.eclipse.copies.forEach((name, file) -> lines.add(file + "  →  " + name));
					}
					if (!p.factory.jars.isEmpty()) {
						lines.add((p.factory.implicit ? "Gradle 컴파일 시 실행을 허용한 확장    " : "Gradle 컴파일 시 실행할 프로세서    ")
								+ String.join(", ", p.factory.jars));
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
				if (clean) {
					text.add("같은 이름의 백업이 있으면 _ant_1, _ant_2 순으로 번호를 붙입니다.");
				}
				return text.toString();
			}

			protected void done() {
				try {
					preview.setText(get());
					preview.setCaretPosition(0);
					if (clean) {
						choices.Load(model);
					}
					loaded = true;
					consent.setEnabled(forced || clean);
					apply.setEnabled(!forced && !clean);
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

	Map<Project, Set<String>> Selections() {
		return selections;
	}

	boolean CleanConfirmed() {
		return confirmed && clean && consent.isSelected();
	}
}
