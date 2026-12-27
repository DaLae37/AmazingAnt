package com.dalae37.amazingant;

import javax.swing.*;
import java.awt.*;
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
		System.out.println("두 JAR 비교 패널, 파일 선택, 경로 입력, 동일·압축 차이·불일치·손상 판정, 취소, 초기화 통과");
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
					Check(dialog.apply.isEnabled() && text.contains("hello_ant_1") && text.contains("build.xml")
							&& text.contains("build.properties") && text.contains("config/compile.xml")
							&& !text.contains("second"), "백업 경로, 삭제할 설정 및 검증 실패 프로젝트 제외");
					Preview(dialog, "gui-apply");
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

	private static void ReferenceFolder(Path path) {
		AtomicBoolean found = new AtomicBoolean();
		SwingUtilities.invokeLater(() -> {
			for (Window window : app.getOwnedWindows()) {
				if (window instanceof DirectoryDialog && window.isShowing()) {
					DirectoryDialog dialog = (DirectoryDialog)window;
					found.set("기존 JAR 폴더 선택".equals(dialog.getTitle()));
					if (path == null) {
						dialog.cancel.doClick();
					} else {
						dialog.picker.setCurrentDirectory(path.toFile());
						dialog.confirm.doClick();
					}
				}
			}
		});
		app.referenceFolder.doClick();
		Check(found.get(), "메인 화면의 기존 JAR 폴더 선택");
	}

	private static void Existing(Path jar, Path temp) throws Exception {
		Path duplicate = temp.resolve("중복");
		Files.copy(jar, Files.createDirectories(duplicate.resolve("1")).resolve("hello.jar"));
		Files.copy(jar, Files.createDirectories(duplicate.resolve("2")).resolve("hello.jar"));
		SwingUtilities.invokeAndWait(() -> {
			Check(jar.equals(app.projects.get(0).reference) && app.projects.get(1).reference == null
					&& app.connections.getText().equals("JAR 연결 1건   미연결 1건"), "프로젝트 분석 시 저장된 폴더 자동 연결");
			app.validate();
			Preview(app, "gui-existing");
			Dimension size = app.getSize();
			app.setSize(app.getMinimumSize());
			app.validate();
			Check(app.referencePath.getWidth() > 40 && app.referenceFolder.isShowing() && app.connections.isShowing(), "작은 화면의 폴더 선택");
			Preview(app, "gui-existing-small");
			app.setSize(size);
			app.validate();
			ReferenceFolder(null);
			Check(!app.busy && jar.equals(app.projects.get(0).reference), "폴더 선택 취소 시 기존 연결 유지");
			app.table.setValueAt(false, 1, 0);
			app.verify.doClick();
			Check(app.busy && !app.mode.isEnabled() && !app.referenceFolder.isEnabled(), "검증 중 방식 변경 차단");
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Project p = app.projects.get(0);
			Check(p.verified && p.existing && p.antLog.isEmpty() && app.apply.isEnabled(), app.log.getText());
			app.mode.setSelectedItem(Project.Mode.BUILD);
			Check(!app.apply.isEnabled() && p.result == null && p.reference == null
					&& !app.referenceFolder.isShowing() && !app.connections.isShowing() && app.table.getColumnCount() == 8,
					"Ant 직접 빌드 전환 시 폴더 숨김 및 이전 검증 결과 초기화");
			app.mode.setSelectedItem(Project.Mode.EXISTING);
			Check(app.busy, "같은 프로젝트에서 기존 JAR 폴더 다시 연결");
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Check(jar.equals(app.projects.get(0).reference), "기존 JAR 폴더 복원");
			ReferenceFolder(duplicate);
			Check(app.busy, "폴더 선택 즉시 자동 연결");
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Project p = app.projects.get(0);
			Check(p.reference == null && p.mapping.contains("중복") && app.connections.getText().contains("미연결 2건"), "중복 연결 차단");
			app.table.setRowSelectionInterval(0, 0);
			Choose(app.assignJar, jar);
			Check(jar.equals(p.reference) && p.mapping.equals("직접 지정") && app.connections.getText().contains("미연결 1건"),
					"미연결 JAR 개별 지정 및 건수 갱신");
			app.clearReference.doClick();
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Check(app.referencePath.getText().isEmpty() && app.projects.stream().noneMatch(p -> p.reference != null)
					&& !app.clearReference.isEnabled() && app.connections.getText().contains("미연결 2건"), "전체 연결 해제");
			app.mode.setSelectedItem(Project.Mode.BUILD);
			app.table.setValueAt(true, 1, 0);
		});
		System.out.println("메인 검증 방식 전환, 기존 JAR 자동 연결, 실제 Gradle 단독 빌드, 미연결·중복·개별 지정·해제 통과");
	}

	private static void Fallback(Path jar) throws Exception {
		AtomicInteger prompts = new AtomicInteger();
		String[] targets = new String[2];
		Timer answer = new Timer(100, e -> {
			for (Window window : app.getOwnedWindows()) {
				if (!(window instanceof JDialog) || !window.isShowing()) {
					continue;
				}
				JDialog dialog = (JDialog)window;
				Component content = dialog.getContentPane().getComponent(0);
				if ("기존 Ant JAR 선택".equals(dialog.getTitle()) && content instanceof JOptionPane) {
					JOptionPane pane = (JOptionPane)content;
					pane.setValue(pane.getOptions()[prompts.getAndIncrement() == 0 ? 0 : 1]);
				} else if ("hello 기존 Ant JAR 지정".equals(dialog.getTitle()) && content instanceof JFileChooser) {
					JFileChooser picker = (JFileChooser)content;
					picker.setSelectedFile(jar.toFile());
					picker.approveSelection();
				} else {
					dialog.dispose();
				}
			}
		});
		try {
			SwingUtilities.invokeAndWait(() -> {
				// 내장판에서는 Ant 설치 경로를 바꿀 수 없으므로 존재하지 않는 Target으로 실패 확인
				if (BundledTools.INCLUDED) {
					for (int i = 0; i < targets.length; i++) {
						targets[i] = app.projects.get(i).target;
						app.projects.get(i).target = "missing-ant-target";
					}
				} else {
					app.options.ant = jar.getParent().resolve("missing-ant").toString();
				}
				answer.start();
				app.verify.doClick();
			});
			Wait();
		} finally {
			SwingUtilities.invokeAndWait(answer::stop);
		}
		SwingUtilities.invokeAndWait(() -> {
			Project hello = app.projects.get(0), second = app.projects.get(1);
			Check(prompts.get() == 2 && hello.verified && hello.existing && jar.equals(hello.reference)
					&& hello.ant.contains("실패") && app.apply.isEnabled(), app.log.getText());
			Check(!second.verified && second.reference == null && "대기".equals(second.gradle), "기존 JAR 선택 건너뛰기");
			app.table.setRowSelectionInterval(0, 0);
			app.disconnectJar.doClick();
		});
		Wait();
		SwingUtilities.invokeAndWait(() -> {
			Check(!app.apply.isEnabled() && app.table.getColumnCount() == 8, "연결 해제 시 기존 JAR 판정 초기화");
			if (BundledTools.INCLUDED) {
				for (int i = 0; i < targets.length; i++) {
					app.projects.get(i).target = targets[i];
				}
			} else {
				app.options.ant = app.options.gradle;
			}
			System.out.println("Ant 실패 시 선택한 기존 JAR로 검증 계속, 건너뛰기 및 연결 해제 통과");
		});
	}

	public static void main(String[] args) throws Exception {
		IntegrationChecks.Distribution();
		Check(!GraphicsEnvironment.isHeadless(), "그래픽 세션 필요");
		Path temp = Files.createTempDirectory("AmazingAnt-gui-").toRealPath();
		Path examples = temp.resolve("examples");
		try {
			Fixtures.Create(examples);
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
				Check(app.table.getColumnCount() == 8, "기존 JAR 열 기본 숨김");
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
				Check("Ant와 Gradle 빌드 후 비교".equals(app.mode.getSelectedItem().toString()) && !app.referenceFolder.isShowing(),
						"기본 검증 방식 및 기존 JAR 폴더 숨김");
				app.mode.setSelectedItem(Project.Mode.EXISTING);
				Check("기존 JAR과 Gradle 빌드 결과 비교".equals(app.mode.getSelectedItem().toString())
						&& app.table.getColumnCount() == 9 && app.referenceFolder.isShowing(), "기존 JAR 검증 시 폴더와 연결 열 표시");
				ReferenceFolder(jar.getParent());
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
				Check(!app.busy && app.table.getColumnCount() == 9, "프로젝트 선택 전 기존 JAR 폴더 즉시 저장");
				Settings(panel -> panel.target.setText("취소"), JOptionPane.CANCEL_OPTION);
				app.dispose();
				app = new AmazingAnt(saved);
				app.setVisible(true);
				Check(app.options.strict && app.options.timeout == 60 && app.options.mode == Project.Mode.EXISTING
						&& app.mode.getSelectedItem() == Project.Mode.EXISTING && app.referencePath.getText().equals(jar.getParent().toString())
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
			Existing(jar, temp);
			Fallback(jar);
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
