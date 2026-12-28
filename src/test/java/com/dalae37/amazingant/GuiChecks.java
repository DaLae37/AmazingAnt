package com.dalae37.amazingant;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;
import java.nio.file.*;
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
			app.compare.doClick();
			Check(panel.isShowing() && !panel.run.isEnabled() && !app.busy, "두 JAR 비교 패널 먼저 열기");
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
		});
		System.out.println("두 JAR 비교 패널, 동일·압축 차이·소스 인코딩 차이·내용 변경·손상 판정, 취소, 초기화 통과");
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
					} else {
						Check(text.contains("hello_ant_1") && text.contains("build.properties") && text.contains("config/compile.xml")
								&& !text.contains("second"), "백업 경로, 삭제할 설정 및 검증 실패 프로젝트 제외");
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
				Check(app.options.mode == Project.Mode.SKIP && app.verify.getText().equals("변환만 실행"), "검증 생략 버튼");
				app.filter.setSelectedItem("인코딩 확인");
				Check(app.table.getRowCount() == 1 && app.table.getValueAt(0, 8).toString().contains("변환 1개"), "인코딩 필터");
				app.filter.setSelectedItem("전체 상태");
				Preview(app, "gui-skip");
				answer.start();
				app.verify.doClick();
				Check(app.busy && !app.mode.isEnabled(), "작업 도중 검증 방식 전환 차단");
			});
			Wait();
			SwingUtilities.invokeAndWait(() -> {
				Project hello = app.projects.get(0), second = app.projects.get(1);
				Check(hello.skipped && !hello.verified && hello.result == null && app.apply.isEnabled(), app.log.getText());
				Check(!second.Ready() && second.reason.contains("미승인") && second.antLog.isEmpty(), second.reason);
				ApplyProject(true);
				app.verify.doClick();
			});
			Wait();
		} finally {
			SwingUtilities.invokeAndWait(answer::stop);
		}
		SwingUtilities.invokeAndWait(() -> {
			Project second = app.projects.get(1);
			Check(prompts.get() == 2 && second.Ready() && second.encodingApproved && second.skipped && !second.verified, app.log.getText());
			app.table.setValueAt(false, 0, 0);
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
			Check(!app.apply.isEnabled() && app.projects.stream().noneMatch(p -> p.skipped), "검증 모드 변경 후 이전 결과 해제");
			second.target = "missing-ant-target";
			app.table.setValueAt(false, 0, 0);
			app.verify.doClick();
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Project second = app.projects.get(1);
			Check(!second.Ready() && second.ant.equals("실패") && second.gradle.equals("대기") && !app.apply.isEnabled(), second.reason);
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
		try {
			Fixtures.Create(examples);
			Fixtures.Legacy(examples.resolve("second/src/Legacy.java"), "MS949");
			UnitChecks.Write(examples.resolve("hello_ant/keep.txt"), "기존 백업");
			UnitChecks.Write(examples.resolve("hello_ant/build.xml"), "이전 Ant 설정");
			Path saved = UnitChecks.Write(temp.resolve("설정/settings.properties"),
					"bundled=" + !BundledTools.INCLUDED + "\nant=이전 Ant\ngradle=이전 Gradle\nnanum=false\nfontSize=18\n");
			Path jar = IntegrationChecks.Baseline(examples.resolve("hello"), temp, IntegrationChecks.Options());
			SwingUtilities.invokeAndWait(() -> {
				Appearance.Configure();
				app = new AmazingAnt(saved);
				app.setVisible(true);
				Check(app.getIconImages().size() == 6, "아이콘 리소스");
				Fonts();
				Preview(app, "gui-empty");
				Check(!app.verify.isEnabled() && !app.apply.isEnabled(), "폴더 선택 전 작업 차단");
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
				app.mode.setSelectedItem(Project.Mode.SKIP);
				Check("검증 안 함".equals(app.mode.getSelectedItem().toString()), "검증 생략 방식");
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
				ApplyProject(true);
				Check(!Files.exists(examples.resolve("hello_ant_1")) && Files.exists(hello.root.resolve("build.xml"))
						&& !Files.exists(hello.root.resolve("build.gradle")), "취소 시 미생성");
				ApplyProject(false);
			});
			Wait();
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
						&& !app.projects.get(0).review.isEmpty() && !app.apply.isEnabled(), "Target 변경 후 백업 폴더 제외");
				app.Start("취소 확인", output -> Thread.sleep(30000), () -> {
					throw new AssertionError("취소 작업 완료 처리");
				});
				app.cancel.doClick();
			});
			Wait();
			SwingUtilities.invokeAndWait(() -> Check(app.current.getText().contains("취소됨") && app.table.isEnabled(), "취소 복구"));
			System.out.println("Swing 아이콘, 현재·하위 폴더 확인, 취소, 전체 선택·해제, 검색, 정렬, 선택, 검증 필터, EDT 응답, 진행률 및 취소 통과");
		} finally {
			SwingUtilities.invokeAndWait(() -> {
				if (app != null) {
					app.dispose();
				}
			});
			Safe.RemoveTree(temp);
		}
	}
}
