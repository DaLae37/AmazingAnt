package com.dalae37.amazingant;

import javax.swing.*;
import javax.swing.tree.TreePath;
import java.awt.event.ActionEvent;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.concurrent.atomic.*;

import static com.dalae37.amazingant.IntegrationChecks.Check;

public final class GuiChecks {
	private static AmazingAnt app;

	private static void Wait() throws Exception {
		long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
		AtomicBoolean busy = new AtomicBoolean(true);
		while (busy.get() && System.nanoTime() < end) {
			Thread.sleep(40);
			SwingUtilities.invokeAndWait(() -> busy.set(app.busy || app.jars.Busy()));
		}
		Check(!busy.get(), "GUI 시간 초과");
	}

	private static void Preview(Window window, String name) {
		if (!Boolean.getBoolean("amazingant.preview")) {
			return;
		}
		window.validate();
		Container content = ((RootPaneContainer)window).getContentPane();
		BufferedImage preview = new BufferedImage(content.getWidth(), content.getHeight(), BufferedImage.TYPE_INT_RGB);
		Graphics2D g = preview.createGraphics();
		try {
			content.printAll(g);
			ImageIO.write(preview, "png", Paths.get("build", name + ".png").toFile());
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		} finally {
			g.dispose();
		}
	}

	private static void Directories(Path examples) {
		DirectoryDialog current = new DirectoryDialog(app, "프로젝트 디렉터리 선택", examples.toFile());
		Timer enter = new Timer(400, e -> {
			current.picker.setSelectedFile(examples.resolve("second").toFile());
			current.picker.setCurrentDirectory(examples.resolve("hello").toFile());
			Timer approve = new Timer(400, event -> {
				Preview(current, "gui-directory");
				if (current.confirm.isEnabled()) {
					current.confirm.doClick();
				} else {
					current.cancel.doClick();
				}
			});
			approve.setRepeats(false);
			approve.start();
		});
		enter.setRepeats(false);
		enter.start();
		Check(examples.resolve("hello").equals(current.Choose()), "하위 디렉터리 진입 후 현재 폴더 확인");
		DirectoryDialog selected = new DirectoryDialog(app, "프로젝트 디렉터리 선택", examples.toFile());
		SwingUtilities.invokeLater(() -> {
			selected.picker.setSelectedFile(examples.resolve("second").toFile());
			selected.confirm.doClick();
		});
		Check(examples.resolve("second").equals(selected.Choose()), "선택한 하위 폴더 확인");
		DirectoryDialog cancelled = new DirectoryDialog(app, "프로젝트 디렉터리 선택", examples.toFile());
		SwingUtilities.invokeLater(cancelled.cancel::doClick);
		Check(cancelled.Choose() == null, "폴더 선택 취소");
		ChooseProject(examples);
	}

	private static void ChooseProject(Path examples) {
		SwingUtilities.invokeLater(() -> {
			for (Window window : app.getOwnedWindows()) {
				if (window instanceof DirectoryDialog && window.isShowing()) {
					DirectoryDialog dialog = (DirectoryDialog)window;
					dialog.picker.setCurrentDirectory(examples.toFile());
					dialog.confirm.doClick();
				}
			}
		});
		app.folder.doClick();
		Check(examples.toString().equals(app.root.getText()), "현재 폴더를 프로젝트 경로로 사용");
	}

	private static void Settings(Consumer<SettingsPanel> change, int answer) {
		AtomicBoolean found = new AtomicBoolean();
		SwingUtilities.invokeLater(() -> {
			for (Window window : app.getOwnedWindows()) {
				if (window instanceof JDialog && window.isShowing()) {
					JDialog dialog = (JDialog)window;
					Component content = dialog.getContentPane().getComponent(0);
					if ("설정".equals(dialog.getTitle()) && content instanceof JOptionPane) {
						JOptionPane pane = (JOptionPane)content;
						SettingsPanel panel = (SettingsPanel)pane.getMessage();
						try {
							change.accept(panel);
							found.set(true);
						} finally {
							pane.setValue(answer);
						}
					} else {
						dialog.dispose();
					}
				}
			}
		});
		app.settings.doClick();
		Check(found.get(), "설정 창");
	}

	private static void Strict(boolean value) {
		Settings(panel -> panel.strict.setSelected(value), JOptionPane.OK_OPTION);
	}

	private static void Fonts() {
		for (Component field : new Component[]{app.table, app.log, app.search, app.jars.left, app.jars.hashes}) {
			Font font = field.getFont();
			Check(font.getPSName().equals("NanumBarunGothic") && font.getSize() == 13 && font.canDisplay('한'),
					field.getClass().getSimpleName() + " " + font);
		}
		for (Component field : new Component[]{app.verify, app.jars.run, app.table.getTableHeader()}) {
			Font font = field.getFont();
			Check(font.getPSName().equals("NanumBarunGothicBold") && font.isBold() && font.getSize() == 13,
					field.getClass().getSimpleName() + " " + font);
		}
		Check(app.table.getRowHeight() == 36, "본문 고정 크기");
	}

	private static void Choose(AbstractButton select, Path jar) {
		AtomicBoolean found = new AtomicBoolean();
		SwingUtilities.invokeLater(() -> {
			for (Window window : app.getOwnedWindows()) {
				if (window instanceof JDialog && window.isShowing()) {
					JDialog dialog = (JDialog)window;
					Component content = dialog.getContentPane().getComponent(0);
					if (content instanceof JFileChooser) {
						JFileChooser picker = (JFileChooser)content;
						found.set(picker.getFileSelectionMode() == JFileChooser.FILES_ONLY);
						if (jar == null) {
							picker.cancelSelection();
						} else {
							picker.setSelectedFile(jar.toFile());
							picker.approveSelection();
						}
					} else {
						dialog.dispose();
					}
				}
			}
		});
		select.doClick();
		Check(found.get(), "JAR 파일 선택");
	}

	private static void Compare(Path jar) throws Exception {
		JarComparisonPanel panel = app.jars;
		Path dir = jar.getParent();
		Path a = UnitChecks.Jar(dir.resolve("기준.jar"), java.util.Collections.singletonMap("message.txt", new byte[]{1}), false);
		Path b = UnitChecks.Jar(dir.resolve("압축.jar"), java.util.Collections.singletonMap("message.txt", new byte[]{1}), true);
		Path c = UnitChecks.Jar(dir.resolve("변경.jar"), java.util.Collections.singletonMap("message.txt", new byte[]{2}), true);
		String file = "demo/Legacy.java", source = "class Legacy { String s = \"가나다\"; }\r\n";
		Path legacy = UnitChecks.Jar(dir.resolve("MS949.jar"), java.util.Collections.singletonMap(file, source.getBytes("MS949")), false);
		Path utf = UnitChecks.Jar(dir.resolve("UTF-8.jar"), java.util.Collections.singletonMap(file, source.getBytes("UTF-8")), false);
		Path edited = UnitChecks.Jar(dir.resolve("소스 변경.jar"),
				java.util.Collections.singletonMap(file, source.replace("가나다", "라마바").getBytes("UTF-8")), false);
		Path broken = UnitChecks.Write(dir.resolve("손상.jar"), "invalid");
		SwingUtilities.invokeAndWait(() -> {
			Check("JAR 비교".equals(app.compare.getText()), "JAR 비교 버튼");
			app.compare.doClick();
			Check(panel.isShowing() && !panel.run.isEnabled() && !app.busy, "JAR 비교 패널 먼저 열기");
			Preview(app, "gui-compare-empty");
			Choose(panel.chooseLeft, jar);
			Check(!panel.run.isEnabled(), "한 파일만 선택한 경우 비교 차단");
			Choose(panel.chooseRight, null);
			Check(panel.left.getText().equals(jar.toString()) && panel.right.getText().isEmpty(), "선택 취소 시 기준 유지");
			Choose(panel.chooseRight, jar);
			panel.run.doClick();
			Check(panel.Busy() && !panel.chooseLeft.isEnabled(), "비교 백그라운드 실행");
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Check(panel.status.getText().contains("바이너리 동일") && panel.hashes.getText().contains("SHA-256")
					&& panel.files.getText().contains("Hello.class"), panel.status.getText());
			Preview(app, "gui-compare");
			panel.left.setText(a.toString());
			panel.right.setText(b.toString());
			Check(panel.hashes.getText().isEmpty() && !panel.details.isShowing(), "경로 변경 시 이전 결과 제거");
			panel.run.doClick();
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Check(panel.status.getText().contains("검증 성공") && panel.status.getText().contains("내부 콘텐츠 동일")
					&& panel.packaging.getText().contains("압축 방식"), panel.status.getText());
			Strict(true);
			Check(panel.status.getText().contains("검증 실패") && !panel.Busy(), "엄격 기준 즉시 재판정");
			Strict(false);
			panel.right.setText(c.toString());
			panel.run.doClick();
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Check(panel.status.getText().contains("리소스 불일치") && panel.differences.getText().contains("message.txt"),
					panel.status.getText());
			Preview(app, "gui-compare-change");
			panel.left.setText(legacy.toString());
			panel.right.setText(utf.toString());
			panel.run.doClick();
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Check(panel.status.getText().contains("소스 인코딩 차이") && panel.status.getText().contains("검증 성공")
					&& panel.details.getSelectedIndex() == 3 && panel.encodings.getText().contains(file), panel.status.getText());
			Preview(app, "gui-source-encoding");
			Strict(true);
			Check(panel.status.getText().contains("검증 실패"), "소스 인코딩 차이 엄격 검증");
			Strict(false);
			panel.right.setText(edited.toString());
			panel.run.doClick();
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Check(panel.status.getText().contains("소스 불일치") && panel.details.getSelectedIndex() == 0
					&& panel.differences.getText().contains("내용 변경"), panel.status.getText());
			panel.right.setText(broken.toString());
			panel.run.doClick();
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Check(panel.status.getText().contains("검증 불가") && !panel.details.isShowing(), "손상된 JAR 처리");
			panel.right.setText(a.toString());
			panel.run.doClick();
			panel.run.doClick();
			Check(!panel.Busy() && panel.status.getText().contains("취소"), "비교 취소");
			panel.clear.doClick();
			Check(panel.left.getText().isEmpty() && panel.right.getText().isEmpty() && !panel.run.isEnabled(), "비교 초기화");
			app.compare.doClick();
			Check(!panel.isShowing() && app.projects.isEmpty() && !app.apply.isEnabled(), "프로젝트로 돌아가기");
			Check("JAR 비교".equals(app.compare.getText()), "목록 복귀 후 JAR 비교 버튼");
		});
		System.out.println("JAR 비교 패널, 동일·압축 차이·소스 인코딩 차이·내용 변경·손상 판정, 취소, 초기화 통과");
	}

	private static void ChooseTool(JTextField field) {
		File home = new File(System.getProperty("gradle.home"));
		SwingUtilities.invokeLater(() -> {
			for (Window window : Window.getWindows()) {
				if (window instanceof DirectoryDialog && window.isShowing()) {
					DirectoryDialog dialog = (DirectoryDialog)window;
					dialog.picker.setCurrentDirectory(home);
					dialog.confirm.doClick();
				}
			}
		});
		for (Component child : field.getParent().getComponents()) {
			if (child instanceof JButton) {
				((JButton)child).doClick();
				break;
			}
		}
		Check(new File(field.getText()).equals(home.getAbsoluteFile()), "설치 경로 찾아보기");
	}

	private static void ApplyProject(boolean cancel) {
		ApplyProject(cancel, false);
	}

	private static void ApplyProject(boolean cancel, boolean mixed) {
		AtomicBoolean completed = new AtomicBoolean();
		long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		Timer confirm = new Timer(80, e -> {
			for (Window window : app.getOwnedWindows()) {
				if (!(window instanceof ApplyDialog) || !window.isShowing()) {
					continue;
				}
				ApplyDialog dialog = (ApplyDialog)window;
				if (!dialog.apply.isEnabled() && System.nanoTime() < limit
						&& dialog.preview.getText().contains("확인 중")) {
					continue;
				}
				((Timer)e.getSource()).stop();
				try {
					String text = dialog.preview.getText();
					Check(dialog.apply.isEnabled() && text.contains("build.xml"), "적용 가능 여부와 삭제할 설정");
					if (mixed) {
						Check(text.contains("second_ant") && text.contains("src/Legacy.java") && text.contains("MS949")
								&& text.contains("UTF-8") && !text.contains("hello_ant"), "백업 경로와 변환 대상 파일별 인코딩");
						Check(!text.contains("삭제할 Eclipse 설정"), "Eclipse 설정이 없는 프로젝트의 삭제 안내 제외");
					} else {
						Check(text.contains("hello_ant_1") && text.contains("build.properties") && text.contains("config/compile.xml")
								&& !text.contains("second"), "백업 경로, 삭제할 설정 및 검증 실패 프로젝트 제외");
						Check(text.contains("백업 후 현재 폴더에서 삭제할 Eclipse 설정") && text.contains(".classpath")
								&& text.contains(".project") && text.contains(".settings") && text.contains(".factorypath")
								&& text.contains("Demo.launch"), "적용 전 Eclipse 설정 삭제 안내");
						Check(text.contains("컴파일 시 실행할 프로세서") && text.contains("lib/generator.jar")
								&& text.contains("자동 실행 안 함") && text.contains("runDemo"), "프로세서와 직접 실행할 작업 안내");
						Check(text.contains("복사할 외부 JAR") && text.contains("공용 라이브러리") && text.contains("lib/tools-1.jar"),
								"적용 전 외부 JAR 원본과 복사 경로 확인");
					}
					if (app.options.mode == Project.Mode.SKIP) {
						Check(dialog.apply.getText().contains("검증 없이"), "검증 생략 경고");
					}
					Preview(dialog, mixed ? "gui-apply-encoding" : "gui-apply");
					(cancel ? dialog.cancel : dialog.apply).doClick();
					completed.set(true);
				} finally {
					dialog.dispose();
				}
			}
		});
		confirm.start();
		app.apply.doClick();
		confirm.stop();
		Check(completed.get() && app.busy != cancel, "백업 후 전환 및 취소");
	}

	// 체크박스 클릭과 스페이스 키가 같은 선택 목록을 변경하는지 실제 트리 경로로 확인
	private static void Toggle(JTree tree, String name, boolean mouse) {
		TreePath path = tree.getPathForRow(0);
		if (!name.isEmpty()) {
			for (String part : name.split("/")) {
				Object parent = path.getLastPathComponent();
				Object child = null;
				for (int i = 0; i < tree.getModel().getChildCount(parent); i++) {
					Object candidate = tree.getModel().getChild(parent, i);
					if (candidate.toString().equals(part)) {
						child = candidate;
						break;
					}
				}
				Check(child != null, "삭제 목록에 누락된 경로 " + name);
				path = path.pathByAddingChild(child);
			}
		}
		tree.scrollPathToVisible(path);
		tree.setSelectionPath(path);
		if (mouse) {
			Rectangle cell = tree.getPathBounds(path);
			tree.dispatchEvent(new MouseEvent(tree, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(),
					0, cell.x + 10, cell.y + cell.height / 2, 1, false, MouseEvent.BUTTON1));
		} else {
			tree.getActionForKeyStroke(KeyStroke.getKeyStroke("SPACE"))
					.actionPerformed(new ActionEvent(tree, ActionEvent.ACTION_PERFORMED, "SPACE"));
		}
	}

	private static void CleanSelection(ApplyDialog dialog, Project p) {
		CleanTree choices = dialog.choices;
		JTree tree = choices.tree;
		Set<String> initial = choices.Selections().get(p);
		Check(tree.isShowing() && initial.equals(p.clean.selected) && initial.contains("build.xml")
				&& !initial.contains("scratch.tmp") && !initial.contains("old/log.txt") && !initial.contains("src/other.txt")
				&& dialog.consent.getText().contains("삭제 목록"), "검증한 정리 기본값 표시");
		Toggle(tree, "build.xml", true);
		Toggle(tree, "src/Version.java", true);
		Toggle(tree, "lib/plugins/optional.jar", false);
		Check(initial.equals(choices.Selections().get(p)), "필수 삭제 설정과 소스, lib JAR 변경 차단");
		Toggle(tree, "", false);
		Set<String> all = choices.Selections().get(p);
		Check(!all.contains("scratch.tmp") && !all.contains("state") && !all.contains("state/cursor.TeMp")
				&& !all.contains("state/Plugin.class"), "개별 선택 항목 및 상위 폴더 일괄 삭제 방지");
		Check(all.contains("old/log.txt") && !all.contains("src/Version.java") && !all.contains("lib/plugins/optional.jar"),
				"프로젝트 일괄 선택 시 보호 항목 제외");
		Toggle(tree, "state/cursor.TeMp", false);
		Toggle(tree, "", true);
		Check(!choices.Selections().get(p).contains("state/cursor.TeMp")
				&& !choices.Selections().get(p).contains("old/log.txt"), "프로젝트 선택 해제 시 개별 선택도 해제");
		Toggle(tree, "", false);
		Check(!choices.Selections().get(p).contains("state/cursor.TeMp"), "프로젝트 재선택에서 개별 선택 항목 제외");
		Toggle(tree, "old/log.txt", true);
		Check(!choices.Selections().get(p).contains("old"), "파일을 남기면 상위 폴더도 유지");
		Toggle(tree, "state/cursor.TeMp", true);
		Check(choices.Selections().get(p).contains("state/cursor.TeMp"), "실행 데이터 개별 선택");
		Toggle(tree, "state", false);
		Check(!choices.Selections().get(p).contains("state/cursor.TeMp"), "개별 선택 항목만 있는 폴더의 선택 해제");
		Toggle(tree, "state/Plugin.class", true);
		choices.reset.doClick();
		Check(initial.equals(choices.Selections().get(p)), "삭제 기본값 복원");
		dialog.consent.doClick();
		Toggle(tree, "old", true);
		Check(!dialog.consent.isSelected() && !dialog.apply.isEnabled(), "삭제 항목 변경 시 재동의");
		Toggle(tree, "scratch.tmp", false);
		Check(choices.Selections().get(p).contains("scratch.tmp"), "임시 파일 개별 선택");
		Toggle(tree, "scratch.tmp", false);
		Set<String> selected = choices.Selections().get(p);
		Check(selected.contains("old") && selected.contains("old/log.txt") && !selected.contains("scratch.tmp")
				&& !selected.contains("src/other.txt") && initial.equals(p.clean.selected), "폴더 삭제와 개별 파일 유지");
	}

	private static void Consent(Project p, boolean cancel) {
		boolean clean = app.options.clean;
		JButton action = clean ? app.apply : app.force;
		Check(action.isShowing() && action.isEnabled(), action.getText() + " 버튼 표시");
		AtomicBoolean completed = new AtomicBoolean();
		long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		Timer confirm = new Timer(80, e -> {
			for (Window window : app.getOwnedWindows()) {
				if (!(window instanceof ApplyDialog) || !window.isShowing()) {
					continue;
				}
				ApplyDialog dialog = (ApplyDialog)window;
				if (dialog.preview.getText().contains("확인 중") && System.nanoTime() < limit) {
					continue;
				}
				((Timer)e.getSource()).stop();
				try {
					String text = dialog.preview.getText();
					Check(text.contains(p.root.getFileName() + "_ant") && (clean || text.contains("build.xml")) && !text.contains("hello_ant")
							&& dialog.apply.getText().equals(clean ? "백업 후 전환 및 정리" : "백업 후 강제 전환"), "적용 대상으로만 백업과 삭제 안내");
					if (clean) {
						CleanSelection(dialog, p);
					} else if (p.skipped) {
						Check(text.contains("검증 안 함") && text.contains("missing.jar") && text.contains("generator.jar")
								&& text.contains("형상관리 정보 또는 캐시 유지  .settings/.svn"), "검증 생략 사유와 보호 경로 확인");
					} else {
						Check(!p.reason.isEmpty() && text.contains(p.reason), "강제 전환 전 실패 사유 확인");
					}
					Check(dialog.consent.isShowing() && !dialog.consent.isSelected() && !dialog.apply.isEnabled(), "기본 미동의");
					Preview(dialog, clean ? "gui-clean-apply" : cancel ? "gui-force-failure" : "gui-force-warning");
					dialog.consent.doClick();
					Check(dialog.apply.isEnabled(), "명시적 동의 후 전환 활성화");
					dialog.consent.doClick();
					Check(!dialog.apply.isEnabled(), "동의 해제 시 전환 차단");
					if (cancel) {
						dialog.cancel.doClick();
					} else {
						dialog.consent.doClick();
						dialog.apply.doClick();
					}
					completed.set(true);
				} finally {
					dialog.dispose();
				}
			}
		});
		confirm.start();
		action.doClick();
		confirm.stop();
		Check(completed.get() && app.busy != cancel, action.getText() + " 확인 또는 취소");
	}

	private static void CleanExample(Path temp) throws Exception {
		Path root = temp.resolve("clean"), backup = temp.resolve("clean_ant");
		Fixtures.SourceJar(root);
		UnitChecks.Write(root.resolve("old/log.txt"), "이전 로그");
		UnitChecks.Write(root.resolve("scratch.tmp"), "보존할 임시 파일");
		UnitChecks.Write(root.resolve("state/cursor.TeMp"), "47");
		UnitChecks.Write(root.resolve("state/Plugin.class"), "plugin");
		UnitChecks.Library(root.resolve("lib/plugins/optional.jar"), "1");
		String original = Safe.Snapshot(root, null);
		SwingUtilities.invokeAndWait(() -> ChooseProject(root));
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			app.projects.get(0).target = "missing-ant-target";
			app.verify.doClick();
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Project p = app.projects.get(0);
			Check(p.ant.equals("실패") && app.force.isVisible(), "일반 검증에서 실패한 프로젝트");
			p.target = "jar";
			app.clean.doClick();
			Check(app.options.clean && p.ant.equals("대기") && !app.apply.isEnabled() && !app.force.isVisible(),
					"정리 모드 선택 후 이전 검증 결과 초기화 및 강제 전환 차단");
			Preview(app, "gui-clean");
			app.verify.doClick();
			Check(app.busy && !app.clean.isEnabled(), "작업 중 정리 방식 변경 차단");
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Project p = app.projects.get(0);
			Check(p.verified && p.clean != null && app.apply.isEnabled() && !app.force.isVisible(), app.log.getText());
			Strict(true);
			Check(!app.apply.isEnabled() && !app.force.isVisible(), "정리 검증 실패 시 강제 전환 차단");
			Strict(false);
			Project other = new Project(root.resolveSibling("other"));
			other.clean = p.clean;
			CleanTree multiple = new CleanTree(() -> {});
			multiple.Load(new CleanTree.Model(Arrays.asList(p, other)));
			Toggle(multiple.tree, "old", false);
			Check(multiple.Selections().get(p).contains("old/log.txt") && multiple.Selections().get(other).equals(p.clean.selected),
					"상대 경로가 같은 다른 프로젝트의 선택 유지");
			Consent(p, true);
		});
		Check(original.equals(Safe.Snapshot(root, null)) && Files.notExists(backup), "정리 취소 후 원본 유지");
		SwingUtilities.invokeAndWait(() -> Consent(app.projects.get(0), false));
		Wait();
		Check(original.equals(Safe.Snapshot(backup, null)) && Files.exists(root.resolve("build.gradle"))
				&& Files.exists(root.resolve("src/Version.java")) && Files.exists(root.resolve("src/other.txt"))
				&& Files.exists(root.resolve("scratch.tmp")) && Files.notExists(root.resolve("old"))
				&& Files.exists(root.resolve("lib/plugins/optional.jar")), "선택 항목만 삭제 및 개별 해제한 파일과 lib JAR 유지");
		SwingUtilities.invokeAndWait(() -> {
			app.clean.doClick();
			Project p = app.projects.get(0);
			Check(!app.options.clean && p.clean != null && root.equals(p.appliedPath) && p.verified, "정리 해제 후 적용 결과 유지");
		});
		System.out.println("Clean Project 트리 선택·해제, 보호 항목, 기본값 복원, 동의와 취소, 재검증 후 백업 및 정리 통과");
	}

	private static void Review(String status, String expected) {
		app.filter.setSelectedItem(status);
		Check(app.table.getRowCount() == 1 && app.table.getValueAt(0, 2).toString().startsWith(status), status + " 필터");
		Rectangle cell = app.table.getCellRect(0, 2, true);
		Component rendered = app.table.prepareRenderer(app.table.getCellRenderer(0, 2), 0, 2);
		Color color = status.equals("수정 필요") ? ReviewPanel.RED : ReviewPanel.AMBER;
		Check(color.equals(rendered.getBackground()) && rendered.getFont().isBold(), "검토 항목 강조");
		app.table.dispatchEvent(new MouseEvent(app.table, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(),
				0, cell.x + 5, cell.y + 5, 0, false));
		Check(app.table.getCursor().getType() == Cursor.HAND_CURSOR, "분석 상태 클릭 안내");
		AtomicBoolean found = new AtomicBoolean();
		SwingUtilities.invokeLater(() -> {
			for (Window w : app.getOwnedWindows()) {
				if (!(w instanceof JDialog) || !w.isShowing()) {
					continue;
				}
				try {
					JOptionPane pane = (JOptionPane)((JDialog)w).getContentPane().getComponent(0);
					JTabbedPane tabs = (JTabbedPane)pane.getMessage();
					ReviewPanel panel = (ReviewPanel)tabs.getSelectedComponent();
					String text = panel.text.getText();
					found.set(tabs.getSelectedIndex() == 0 && panel.title.getText().contains(status) && text.contains(expected)
							&& text.contains(".classpath") && text.contains("원인") && text.contains("방법")
							&& !text.contains("privateValue") && !panel.text.isEditable());
					Preview(w, "수정 필요".equals(status) ? "gui-review-required" : "gui-review-optional");
				} finally {
					w.dispose();
				}
			}
		});
		app.table.dispatchEvent(new MouseEvent(app.table, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(),
				0, cell.x + 5, cell.y + 5, 1, false, MouseEvent.BUTTON1));
		Check(found.get(), status + " 한 번 클릭 후 검토 내용과 수정 방법 표시");
	}

	private static void ReviewExamples(Path temp) throws Exception {
		Path group = temp.resolve("review"), blocked = group.resolve("blocked"), optional = group.resolve("optional");
		Fixtures.SourceJar(blocked);
		Fixtures.SourceJar(optional);
		UnitChecks.Write(blocked.resolve(".classpath"), "<classpath><classpathentry kind='lib' path='.svn/hidden.jar'/>"
				+ "<classpathentry kind='lib' path='https://example.invalid/a.jar?token=privateValue'/>"
				+ "<classpathentry kind='lib' path='lib/missing.jar'/></classpath>");
		UnitChecks.Write(optional.resolve(".classpath"), "<classpath><classpathentry kind='var' path='SHARED_LIB/core.jar'/>"
				+ "<classpathentry kind='con' path='org.eclipse.jdt.USER_LIBRARY/company'/>"
				+ "<classpathentry kind='src' path='/shared'/></classpath>");
		SwingUtilities.invokeAndWait(() -> ChooseProject(group));
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Preview(app, "gui-review");
			Review("수정 필요", "path=\".svn/hidden.jar\"");
			Review("확인 권장", "Classpath Variables");
		});
		System.out.println("수정 필요와 확인 권장 필터, 한 번 클릭, 파일·속성·조치와 민감정보 제외 표시 통과");
	}

	private static void ForceExample(Path temp, AtomicInteger extensions) throws Exception {
		Path root = temp.resolve("force"), lib = Files.createDirectories(root.resolve("lib"));
		Fixtures.SourceJar(root);
		Files.copy(Fixtures.Processor(temp.resolve("implicit")), lib.resolve("generator.jar"));
		UnitChecks.Jar(lib.resolve("owner.jar"), Collections.singletonMap("META-INF/MANIFEST.MF",
				"Manifest-Version: 1.0\r\nClass-Path: missing.jar\r\n\r\n".getBytes(StandardCharsets.UTF_8)), false);
		Path file = root.resolve("build.xml");
		UnitChecks.Write(file, new String(Safe.Read(file), StandardCharsets.UTF_8)
				.replace("<javac ", "<javac classpath='lib/generator.jar;lib/owner.jar' "));
		UnitChecks.Write(root.resolve(".classpath"), "<classpath><classpathentry kind='con' path='org.eclipse.jdt.junit.JUNIT_CONTAINER/4'/></classpath>");
		Path metadata = UnitChecks.Write(root.resolve(".settings/.svn/entries"), "keep");
		Path prefs = UnitChecks.Write(root.resolve(".settings/compiler.prefs"), "encoding=UTF-8");
		String original = Safe.Snapshot(root, null);
		SwingUtilities.invokeAndWait(() -> {
			app.mode.setSelectedItem(Project.Mode.SKIP);
			ChooseProject(root);
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Check(app.projects.size() == 1 && !app.force.isVisible() && !app.apply.isEnabled(), "분석만 한 경우 강제 전환 차단");
			app.verify.doClick();
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Check(extensions.get() == 1 && !app.force.isVisible() && !app.apply.isEnabled(), app.log.getText());
			app.verify.doClick();
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Project p = app.projects.get(0);
			Check(extensions.get() == 2 && p.factoryApproved && p.Forceable() && !p.Ready() && !app.apply.isEnabled(), app.log.getText());
			app.filter.setSelectedItem("검증 실패");
			Check(app.table.getRowCount() == 0, "검증을 생략한 경우 주의사항과 검증 실패 구분");
			app.filter.setSelectedItem("확인 권장");
			Check(app.table.getRowCount() == 1, "누락된 의존성 주의사항 필터");
			app.filter.setSelectedItem("강제 전환 대상");
			Check(app.table.getRowCount() == 1, "강제 전환 대상 필터");
			app.all.doClick();
			Check(!app.force.isVisible(), "체크 해제 시 강제 전환 버튼 숨김");
			app.all.doClick();
			Preview(app, "gui-force");
			Consent(p, false);
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Project p = app.projects.get(0);
			app.filter.setSelectedItem("강제 전환 완료");
			Check(p.forced && !p.verified && p.skipped && root.equals(p.appliedPath) && !p.Forceable()
					&& !app.apply.isEnabled() && !app.force.isVisible() && app.table.getRowCount() == 1
					&& app.table.getValueAt(0, 7).equals("강제 전환 완료"), app.log.getText());
		});
		Check(original.equals(Safe.Snapshot(temp.resolve("force_ant"), null)) && Files.exists(metadata) && Files.notExists(prefs)
				&& Files.notExists(file) && Files.exists(root.resolve("build.gradle")), "강제 전환 후 원본 백업과 SVN 보존");
		System.out.println("컴파일러 확장 승인과 거부, 강제 전환 대상 구분, 명시적 동의와 취소, 백업 및 SVN 유지 통과");
	}

	private static JButton EncodingButton(int row) {
		JTable table = app.table;
		Component cell = table.prepareRenderer(table.getCellRenderer(row, 8), row, 8);
		for (Component child : ((Container)cell).getComponents()) {
			if (child instanceof JButton && "변경".equals(((JButton)child).getText())) {
				return (JButton)child;
			}
		}
		throw new AssertionError("소스 인코딩 변경 버튼 누락");
	}

	private static void EclipseDetail() {
		AtomicBoolean found = new AtomicBoolean();
		SwingUtilities.invokeLater(() -> {
			for (Window w : app.getOwnedWindows()) {
				if (w instanceof JDialog && w.isShowing() && "hello 상세".equals(((JDialog)w).getTitle())) {
					try {
						JOptionPane pane = (JOptionPane)((JDialog)w).getContentPane().getComponent(0);
						JTabbedPane tabs = (JTabbedPane)pane.getMessage();
						tabs.setSelectedIndex(tabs.indexOfTab("Eclipse 설정"));
						JScrollPane scroll = (JScrollPane)tabs.getSelectedComponent();
						String text = ((JTextArea)scroll.getViewport().getView()).getText();
						found.set(text.contains("generator.jar") && text.contains("미승인") && text.contains("Demo.launch")
								&& text.contains("runDemo") && !text.contains("sampleValue"));
						Preview(w, "gui-eclipse-detail");
					} finally {
						w.dispose();
					}
				}
			}
		});
		app.table.setRowSelectionInterval(0, 0);
		Rectangle cell = app.table.getCellRect(0, 1, true);
		app.table.dispatchEvent(new MouseEvent(app.table, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(),
				0, cell.x + 5, cell.y + 5, 2, false, MouseEvent.BUTTON1));
		Check(found.get(), "Eclipse 상세에서 프로세서 승인 상태와 실행 작업 표시 및 인수 값 제외");
	}

	private static Timer EclipseApproval(AtomicInteger prompts, AtomicInteger factories, AtomicInteger extensions) {
		return new Timer(100, e -> {
			for (Window w : app.getOwnedWindows()) {
				if (!(w instanceof JDialog) || !w.isShowing()) {
					continue;
				}
				String title = ((JDialog)w).getTitle();
				boolean factory = title.endsWith("프로세서 실행 확인");
				boolean extension = title.endsWith("컴파일러 확장 실행 확인");
				if (!factory && !extension && !title.endsWith("IDE JAR 사용 확인")) {
					continue;
				}
				JOptionPane pane = (JOptionPane)((JDialog)w).getContentPane().getComponent(0);
				int answer = 1;
				try {
					Object[] message = (Object[])pane.getMessage();
					JScrollPane preview = (JScrollPane)message[message.length - 1];
					String text = ((JTextArea)preview.getViewport().getView()).getText();
					boolean skip = app.options.mode == Project.Mode.SKIP;
					Check("건너뛰기".equals(pane.getInitialValue()) && message[1].toString().contains(skip ? "검증 안 함" : "임시 사본"),
							"검증 방식별 안내 및 기본 선택");
					if (extension) {
						Check("컴파일러 확장 실행 허용".equals(pane.getOptions()[0]) && text.contains("generator.jar")
								&& text.contains("missing.jar") && message[0].toString().contains("코드를 실행"),
								"클래스패스 컴파일러 확장과 누락된 의존성 경고");
						Preview(w, "gui-extension");
					} else if (factory) {
						Check("프로세서 실행 허용".equals(pane.getOptions()[0]) && text.contains("generator.jar")
								&& message[0].toString().contains("코드를 실행") && message[1].toString().contains("적용 후"),
								"프로세서 실행 경고와 적용 후 안내");
						Preview(w, skip ? "gui-factory-skip" : "gui-factory-build");
					} else {
						Check("JAR 사용 허용".equals(pane.getOptions()[0]) && text.contains("공용 라이브러리")
								&& text.contains("lib/tools-1.jar"), "JAR 확인 경로");
						Preview(w, skip ? "gui-eclipse-skip" : "gui-eclipse-build");
					}
					// 일반 JAR과 프로세서, 컴파일러 확장을 각각 한 번씩 거부하고 재시도부터 승인
					answer = (extension ? extensions : factory ? factories : prompts).getAndIncrement() == 0 ? 1 : 0;
				} finally {
					pane.setValue(pane.getOptions()[answer]);
				}
			}
		});
	}

	private static void EncodingAndSkip() throws Exception {
		AtomicInteger prompts = new AtomicInteger();
		Timer answer = new Timer(100, e -> {
			for (Window w : app.getOwnedWindows()) {
				if (!(w instanceof JDialog) || !w.isShowing()) {
					continue;
				}
				JDialog dialog = (JDialog)w;
				if (dialog.getTitle().endsWith("인코딩 변환 확인")) {
					JOptionPane pane = (JOptionPane)dialog.getContentPane().getComponent(0);
					Preview(dialog, "gui-encoding-confirm");
					pane.setValue(pane.getOptions()[prompts.getAndIncrement() == 0 ? 1 : 0]);
				}
			}
		});
		try {
			SwingUtilities.invokeAndWait(() -> {
				Check(app.options.mode == Project.Mode.SKIP && app.verify.getText().equals("변환 준비")
						&& app.verify.getToolTipText().contains("프로젝트 적용"), "검증 생략 시 변환 준비 및 적용 안내");
				app.filter.setSelectedItem("IDE JAR 추가");
				Check(app.table.getRowCount() == 1 && app.table.getValueAt(0, 1).equals("hello"), "Eclipse JAR 필터");
				app.filter.setSelectedItem("인코딩 확인");
				Check(app.table.getRowCount() == 1 && app.table.getValueAt(0, 8).toString().contains("변환 1개"), "인코딩 필터");
				app.filter.setSelectedItem("전체 상태");
				EclipseDetail();
				Preview(app, "gui-skip");
				answer.start();
				app.verify.doClick();
				Check(app.busy && !app.mode.isEnabled(), "작업 도중 검증 방식 전환 차단");
			});
			Wait();
			SwingUtilities.invokeAndWait(() -> {
				Project hello = app.projects.get(0), second = app.projects.get(1);
				Check(!hello.Ready() && !hello.eclipseApproved && hello.antLog.isEmpty() && !app.apply.isEnabled() && !app.force.isVisible()
						&& !Files.exists(hello.root.resolve("lib/tools-1.jar")), "외부 JAR 미승인 시 복사 및 적용 차단");
				Check(!second.Ready() && second.reason.contains("미승인") && second.antLog.isEmpty(), second.reason);
				app.table.setValueAt(false, 1, 0);
				app.verify.doClick();
			});
			Wait();
			SwingUtilities.invokeAndWait(() -> {
				Project hello = app.projects.get(0);
				Check(!hello.Ready() && !hello.factoryApproved && hello.reason.contains("미승인") && !app.force.isVisible()
						&& !app.apply.isEnabled() && !Files.exists(hello.root.resolve("lib/generator.jar")), "프로세서 미승인 시 적용 차단");
				app.verify.doClick();
			});
			Wait();
			SwingUtilities.invokeAndWait(() -> {
				Project hello = app.projects.get(0);
				Check(hello.eclipseApproved && hello.factoryApproved && hello.skipped && !hello.verified && hello.result == null && app.apply.isEnabled()
						&& !Files.exists(hello.root.resolve("lib/tools-1.jar")), app.log.getText());
				Check(app.current.getText().contains("변환 준비 완료") && app.current.getText().contains("프로젝트 적용")
						&& !Files.exists(hello.root.resolve("build.gradle")), "원본 변경 없이 변환 준비 후 적용 안내");
				ApplyProject(true);
				app.table.setValueAt(false, 0, 0);
				app.table.setValueAt(true, 1, 0);
				app.verify.doClick();
			});
			Wait();
		} finally {
			SwingUtilities.invokeAndWait(answer::stop);
		}
		SwingUtilities.invokeAndWait(() -> {
			Project second = app.projects.get(1);
			Check(prompts.get() == 2 && second.Ready() && second.encodingApproved && second.skipped && !second.verified, app.log.getText());
			ApplyProject(true, true);
			app.table.setValueAt(true, 0, 0);
			app.filter.setSelectedItem("인코딩 확인");
			Check(app.table.getRowCount() == 1 && app.table.convertRowIndexToModel(0) == 1
					&& EncodingButton(0).isEnabled(), "필터 적용 후 변경 버튼 표시");
			Rectangle cell = app.table.getCellRect(0, 8, true);
			int x = cell.x + cell.width - 30, y = cell.y + cell.height / 2;
			app.table.dispatchEvent(new MouseEvent(app.table, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(),
					0, x, y, 0, false));
			Check(app.table.getCursor().getType() == Cursor.HAND_CURSOR, "인코딩 변경 커서 표시");
			SwingUtilities.invokeLater(() -> {
				for (Window w : app.getOwnedWindows()) {
					if (w instanceof JDialog && w.isShowing() && ((JDialog)w).getTitle().endsWith("소스 인코딩")) {
						JOptionPane pane = (JOptionPane)((JDialog)w).getContentPane().getComponent(0);
						JPanel group = (JPanel)((Object[])pane.getMessage())[0];
						Preview(w, "gui-encoding");
						((JComboBox<?>)group.getComponent(2)).setSelectedIndex(2);
						pane.setValue(JOptionPane.OK_OPTION);
					}
				}
			});
			app.table.dispatchEvent(new MouseEvent(app.table, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(),
					0, x, y, 1, false, MouseEvent.BUTTON1));
			Check(app.busy && !second.Ready(), "설정 변경 시 해당 결과만 초기화");
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Project second = app.projects.get(1);
			Check(app.projects.get(0).Ready() && !second.encodingApproved && !second.Ready()
					&& second.charset.target.equals("MS949") && second.charset.changes.isEmpty(), app.log.getText());
			app.filter.setSelectedItem("전체 상태");
			app.mode.setSelectedItem(Project.Mode.BUILD);
			Check(!app.apply.isEnabled() && app.projects.stream().noneMatch(p -> p.skipped || p.eclipseApproved || p.factoryApproved),
					"검증 모드 변경 후 이전 결과 및 JAR, 프로세서 승인 해제");
			second.target = "missing-ant-target";
			app.table.setValueAt(false, 0, 0);
			app.verify.doClick();
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Project second = app.projects.get(1);
			Check(!second.Ready() && second.ant.equals("실패") && second.gradle.equals("대기") && !app.apply.isEnabled()
					&& app.force.isShowing() && app.force.isEnabled(), second.reason);
			second.target = "package";
			app.table.setValueAt(true, 0, 0);
			System.out.println("검증 생략, 인코딩 승인·거부, 프로젝트별 재검사, Ant 실패 후 검증 중단 통과");
		});
	}

	public static void main(String[] args) throws Exception {
		IntegrationChecks.Distribution();
		Check(!GraphicsEnvironment.isHeadless(), "그래픽 세션 필요");
		Path temp = Files.createTempDirectory("AmazingAnt-gui-").toRealPath();
		Path examples = temp.resolve("examples");
		AtomicInteger approvals = new AtomicInteger(), factories = new AtomicInteger(), extensions = new AtomicInteger();
		Timer eclipse = EclipseApproval(approvals, factories, extensions);
		try {
			Fixtures.Create(examples);
			Fixtures.Legacy(examples.resolve("second/src/Legacy.java"), "MS949");
			UnitChecks.Write(examples.resolve("hello_ant/keep.txt"), "기존 백업");
			UnitChecks.Write(examples.resolve("hello_ant/build.xml"), "이전 Ant 설정");
			Path saved = UnitChecks.Write(temp.resolve("설정/settings.properties"),
					"bundled=" + !BundledTools.INCLUDED + "\nant=이전 Ant\ngradle=이전 Gradle\nnanum=false\nfontSize=18\n");
			Path jar = IntegrationChecks.Baseline(examples.resolve("hello"), temp, IntegrationChecks.Options());
			Path external = UnitChecks.Library(examples.resolve("공용 라이브러리/tools-1.jar"), "1");
			UnitChecks.Write(examples.resolve("hello/.classpath"),
					"<classpath><classpathentry kind=\"lib\" path=\"../공용 라이브러리/tools-1.jar\"/></classpath>");
			UnitChecks.Write(examples.resolve("hello/.project"), "<projectDescription><name>hello</name></projectDescription>");
			UnitChecks.Write(examples.resolve("hello/.settings/team/compile.prefs"), "encoding=UTF-8\n");
			Path processor = Fixtures.Processor(temp.resolve("processor"));
			UnitChecks.Write(examples.resolve("hello/.factorypath"),
					"<factorypath><factorypathentry kind=\"EXTJAR\" id=\"" + processor.toString().replace('\\', '/').replace("&", "&amp;")
							+ "\" enabled=\"true\" runInBatchMode=\"false\"/></factorypath>");
			UnitChecks.Write(examples.resolve("hello/Demo.launch"),
					"<launchConfiguration type=\"org.eclipse.jdt.launching.localJavaApplication\">"
							+ "<stringAttribute key=\"org.eclipse.jdt.launching.MAIN_TYPE\" value=\"demo.Hello\"/>"
							+ "<stringAttribute key=\"org.eclipse.jdt.launching.PROJECT_ATTR\" value=\"hello\"/>"
							+ "<stringAttribute key=\"org.eclipse.jdt.launching.PROGRAM_ARGUMENTS\" value=\"sampleValue\"/>"
							+ "</launchConfiguration>");
			String original = Safe.Snapshot(examples.resolve("hello"), null);
			SwingUtilities.invokeAndWait(() -> {
				Appearance.Configure();
				app = new AmazingAnt(saved);
				app.setVisible(true);
				Check(app.getIconImages().size() == 6, "아이콘 리소스");
				Fonts();
				Preview(app, "gui-empty");
				Check(!app.verify.isEnabled() && !app.apply.isEnabled() && !app.force.isVisible(), "폴더 선택 전 작업 차단");
				Check(app.table.getColumnCount() == 9 && app.table.getColumnName(8).equals("소스 인코딩"), "인코딩 열");
				Settings(panel -> {
					Window window = SwingUtilities.getWindowAncestor(panel);
					Check(panel.strict.isShowing() && panel.target.isShowing() && panel.timeout.isShowing(), "한 화면에서 빌드 및 엄격 검증 설정");
					Check(panel.target.getFont().getPSName().equals("NanumBarunGothic")
							&& panel.target.getFont().getSize() == 13, "설정 화면 글꼴");
					Preview(window, "gui-settings");
					Preview(window, BundledTools.INCLUDED ? "gui-build-full" : "gui-build");
					Check(panel.jdk.isShowing() && panel.jdk.isEditable(), "빌드용 JDK 경로 선택");
					if (BundledTools.INCLUDED) {
						Check(panel.ant == null && panel.gradle == null && app.options.ant.isEmpty()
								&& app.options.gradle.isEmpty(), "내장판의 외부 도구 경로 차단");
					} else {
						Check(panel.ant.isShowing() && panel.gradle.isShowing()
								&& panel.ant.getText().equals("이전 Ant") && panel.gradle.getText().equals("이전 Gradle"),
								"비내장판의 외부 경로 복원");
					}
					panel.strict.doClick();
					panel.target.setText("취소");
				}, JOptionPane.CANCEL_OPTION);
				Check(!app.options.strict && app.options.mode == Project.Mode.BUILD && app.options.target.isEmpty(), "설정 취소");
				Check("Ant와 Gradle 빌드 후 비교".equals(app.mode.getSelectedItem().toString()) && app.mode.getItemCount() == 2,
						"기본 검증 방식");
				Check(app.clean.isShowing() && app.clean.isEnabled() && !app.clean.isSelected() && !app.options.clean, "정리 모드 기본 해제");
				app.clean.doClick();
				app.mode.setSelectedItem(Project.Mode.SKIP);
				Check("검증 안 함".equals(app.mode.getSelectedItem().toString()) && !app.clean.isSelected()
						&& !app.options.clean && !app.clean.isEnabled(), "검증 생략 시 정리 해제 및 차단");
				Fonts();
				Settings(panel -> {
					panel.strict.setSelected(true);
					if (!BundledTools.INCLUDED) {
						panel.ant.setText("테스트 Ant");
						panel.gradle.setText("테스트 Gradle");
					}
					panel.target.setText("compile");
					panel.timeout.setValue(60);
				}, JOptionPane.OK_OPTION);
				Check(!app.busy && app.table.getColumnCount() == 9, "프로젝트 선택 전 검증 방식 저장");
				Settings(panel -> panel.target.setText("취소"), JOptionPane.CANCEL_OPTION);
				app.dispose();
				app = new AmazingAnt(saved);
				app.setVisible(true);
				Check(app.options.strict && app.options.timeout == 60 && app.options.mode == Project.Mode.SKIP
						&& app.mode.getSelectedItem() == Project.Mode.SKIP
						&& app.options.ant.equals(BundledTools.INCLUDED ? "" : "테스트 Ant")
						&& app.options.gradle.equals(BundledTools.INCLUDED ? "" : "테스트 Gradle") && app.options.target.equals("compile")
						&& app.table.getColumnCount() == 9, "종료 후 설정 복구");
				Fonts();
				Settings(panel -> {
					if (!BundledTools.INCLUDED) {
						ChooseTool(panel.ant);
						ChooseTool(panel.gradle);
					}
					panel.target.setText("");
					panel.strict.setSelected(false);
				}, JOptionPane.OK_OPTION);
				System.out.println("나눔바른고딕 13pt 고정, 글꼴 설정 제외, 재실행 시 빌드 환경 및 검증 설정 복구 통과");
			});
			if (BundledTools.INCLUDED) {
				String stored = new String(Safe.Read(saved), java.nio.charset.StandardCharsets.UTF_8);
				Check(stored.contains("ant=이전 Ant") && stored.contains("gradle=이전 Gradle"), "내장판에서 비내장판 설치 경로 보존");
			}
			Compare(jar);
			SwingUtilities.invokeAndWait(() -> {
				Directories(examples);
				Check(app.busy && app.cancel.isEnabled(), "폴더 선택 즉시 백그라운드 분석");
			});
			Wait();
			SwingUtilities.invokeAndWait(() -> {
				Check(app.table.getRowCount() == 2 && app.verify.isEnabled() && !app.apply.isEnabled(), app.log.getText());
				Check(app.projects.stream().noneMatch(p -> p.verified), "분석만 한 경우 적용 금지");
				eclipse.start();
			});
			EncodingAndSkip();
			SwingUtilities.invokeAndWait(() -> {
				Strict(true);
				Check(app.all.isSelected(), "전체 선택 상태");
				app.all.doClick();
				Check(app.projects.stream().noneMatch(p -> p.checked), "전체 선택 해제");
				app.all.doClick();
				Check(app.projects.stream().allMatch(p -> p.checked), "전체 선택");
				app.search.setText("hello");
				Check(app.table.getRowCount() == 1, "검색");
				app.search.setText("");
				app.sorter.toggleSortOrder(1);
				app.table.setValueAt(false, 1, 0);
				app.verify.doClick();
			});
			AtomicBoolean responsive = new AtomicBoolean();
			SwingUtilities.invokeAndWait(() -> responsive.set(app.busy));
			Wait();
			SwingUtilities.invokeAndWait(() -> {
				Project hello = app.projects.get(0);
				Comparison.Result result = hello.result;
				Check(approvals.get() == 4 && factories.get() == 3 && hello.eclipseApproved && hello.factoryApproved
						&& !Files.exists(hello.root.resolve("lib/tools-1.jar")) && !Files.exists(hello.root.resolve("lib/generator.jar")),
						"검증 시 외부 JAR 및 프로세서 재승인과 원본 유지");
				Check(!app.apply.isEnabled() && !hello.verified && app.table.getValueAt(0, 6).toString().contains("엄격 실패"), app.log.getText());
				app.filter.setSelectedItem("검증 실패");
				Check(app.table.getRowCount() == 2, "엄격 검증 실패 필터");
				Strict(false);
				Check(app.table.getRowCount() == 1 && app.apply.isEnabled() && hello.verified && hello.reason.isEmpty(), "일반 검증 전환");
				Check(app.counts.getText().equals("성공 1건   실패 1건"), app.counts.getText());
				Strict(true);
				Check(app.table.getRowCount() == 2 && !hello.verified && hello.strict, "엄격 검증 재적용");
				Strict(false);
				Check(hello.result == result && !hello.strict && !app.busy, "재빌드 없이 비교 결과 재사용");
				app.filter.setSelectedItem("전체 상태");
				app.compare.doClick();
				app.compare.doClick();
				Check(app.projects.get(0).result == result && app.apply.isEnabled() && !app.projects.get(1).checked,
						"비교 화면 왕복 후 검증 결과와 선택 유지");
				Dimension size = app.getSize();
				app.setSize(app.getMinimumSize());
				app.validate();
				Fonts();
				Preview(app, "gui-small");
				app.setSize(size);
				app.validate();
				Preview(app, "gui");
				app.filter.setSelectedItem("검증 성공");
				Check(responsive.get() && app.table.getRowCount() == 1 && app.progress.getValue() == 100, app.log.getText());
				Check(app.table.getValueAt(0, 1).equals("hello"), "정렬 및 체크박스");
				app.all.doClick();
				Check(app.projects.get(1).checked && !app.projects.get(1).verified, "필터로 가려진 실패 프로젝트 선택");
				Check(app.force.isShowing() && app.apply.isEnabled(), "일반 적용과 강제 전환 대상 분리");
				Consent(app.projects.get(1), true);
				Check(!Files.exists(examples.resolve("second_ant")) && !Files.exists(examples.resolve("second/build.gradle")),
						"강제 전환 취소 시 원본 유지");
				ApplyProject(true);
				Check(!Files.exists(examples.resolve("hello_ant_1")) && Files.exists(hello.root.resolve("build.xml"))
						&& !Files.exists(hello.root.resolve("build.gradle")), "취소 시 미생성");
			});
			Check(original.equals(Safe.Snapshot(examples.resolve("hello"), null)), "적용 취소 후 Eclipse 설정과 원본 유지");
			SwingUtilities.invokeAndWait(() -> ApplyProject(false));
			Wait();
			Check(original.equals(Safe.Snapshot(examples.resolve("hello_ant_1"), null))
					&& !Files.exists(examples.resolve("hello/.classpath")) && !Files.exists(examples.resolve("hello/.project"))
					&& !Files.exists(examples.resolve("hello/.settings")) && !Files.exists(examples.resolve("hello/.factorypath"))
					&& !Files.exists(examples.resolve("hello/Demo.launch")), "Eclipse 설정 전체 백업 및 현재 폴더에서 삭제");
			Check(Safe.Hash(external).equals(Safe.Hash(examples.resolve("hello/lib/tools-1.jar")))
					&& Safe.Hash(processor).equals(Safe.Hash(examples.resolve("hello/lib/generator.jar")))
					&& !Files.exists(examples.resolve("hello_ant_1/lib/tools-1.jar")), "적용 시에만 외부 JAR 복사");
			System.out.println("Eclipse JAR 및 프로세서 승인·거부, 실행 작업 상세, 검증 방식별 재확인, 설정 백업 및 삭제, lib 복사 통과");
			SwingUtilities.invokeAndWait(() -> {
				Path target = examples.resolve("hello"), backup = examples.resolve("hello_ant_1");
				app.filter.setSelectedItem("적용 완료");
				Check(!EncodingButton(0).isEnabled(), "적용 완료 후 인코딩 변경 차단");
				Check(app.table.getRowCount() == 1 && app.table.getValueAt(0, 7).equals("적용 완료")
						&& target.equals(app.projects.get(0).appliedPath)
						&& Files.isRegularFile(target.resolve("build.gradle"))
						&& Files.isRegularFile(target.resolve("settings.gradle"))
						&& !Files.exists(target.resolve("build.xml")) && backup.equals(app.projects.get(0).backupPath)
						&& Files.isRegularFile(backup.resolve("build.xml")) && Files.isRegularFile(examples.resolve("hello_ant/keep.txt"))
						&& !Files.exists(examples.resolve("second_ant"))
						&& !Files.exists(examples.resolve("second/build.gradle"))
						&& app.projects.get(1).applied.equals("대기") && !app.apply.isEnabled()
						&& app.counts.getText().equals("성공 1건   실패 0건"), app.log.getText());
				app.filter.setSelectedItem("전체 상태");
				System.out.println("엄격 검증 해제 후 재빌드 없이 백업 후 전환, 경로 확인 및 취소 통과");
				Settings(panel -> panel.target.setText("jar"), JOptionPane.OK_OPTION);
				Check(app.busy && !app.apply.isEnabled(), "Ant Target 변경 시 자동 재분석");
			});
			Wait();
			SwingUtilities.invokeAndWait(() -> {
				Check(app.projects.size() == 1 && app.projects.get(0).name.equals("second")
						&& !app.projects.get(0).review.isEmpty() && !app.apply.isEnabled() && !app.force.isVisible(),
						"Target 변경 후 백업 폴더 제외 및 수동 검토 대상 강제 전환 차단");
				app.Start("취소 확인", output -> Thread.sleep(30000), () -> {
					throw new AssertionError("취소 작업 완료 처리");
				});
				app.cancel.doClick();
			});
			Wait();
			SwingUtilities.invokeAndWait(() -> Check(app.current.getText().contains("취소됨") && app.table.isEnabled(), "취소 복구"));
			System.out.println("Swing 아이콘, 현재·하위 폴더 확인, 취소, 전체 선택·해제, 검색, 정렬, 선택, 검증 필터, EDT 응답, 진행률 및 취소 통과");
			CleanExample(temp);
			ForceExample(temp, extensions);
			ReviewExamples(temp);
		} finally {
			SwingUtilities.invokeAndWait(() -> {
				eclipse.stop();
				if (app != null) {
					app.dispose();
				}
			});
			Safe.RemoveTree(temp);
		}
	}
}
