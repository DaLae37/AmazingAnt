package com.dalae37.amazingant;

import java.awt.*;
import java.nio.file.Path;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

import static com.dalae37.amazingant.Appearance.*;

final class SettingsPanel extends JPanel {
	private static final long serialVersionUID = 1L;
	final JCheckBox strict = new JCheckBox("엄격 검증 (SHA-256)");
	final JTextField jdk, ant, gradle, target;
	final JSpinner timeout;

	SettingsPanel(Project.Options options) {
		super(new GridLayout(0, 1, 0, 5));
		setOpaque(false);
		setBorder(new EmptyBorder(6, 8, 6, 8));
		jdk = new JTextField(options.jdk, 36);
		target = new JTextField(options.target, 12);
		timeout = new JSpinner(new SpinnerNumberModel(options.timeout, 1, 86400, 10));
		add(Row("JDK 설치 경로", Directory("JDK 설치 경로", jdk)));
		if (BundledTools.INCLUDED) {
			ant = gradle = null;
			add(Row("내장 빌드 도구", Hint("선택한 JDK 버전에 맞춰 Ant와 Gradle을 자동으로 사용합니다.")));
			add(Row("JDK 8~16", Hint("Apache Ant 1.10.15   ·   Gradle 8.14.9")));
			add(Row("JDK 17 이상", Hint("Apache Ant 1.10.17   ·   Gradle 9.9.3")));
		} else {
			ant = new JTextField(options.ant);
			gradle = new JTextField(options.gradle);
			add(Row("Ant 설치 경로", Directory("Ant 설치 경로", ant)));
			add(Row("Gradle 설치 경로", Directory("Gradle 설치 경로", gradle)));
			add(Hint("경로를 비워 두면 ANT_HOME, GRADLE_HOME과 PATH에서 찾습니다."));
		}
		add(Row("Ant Target", Group(target, new JLabel("빌드 제한 시간(초)"), timeout)));
		add(Hint("비워 두면 build.xml의 기본 Target을 사용합니다. Gradle은 jar 작업을 실행합니다."));
		strict.setSelected(options.strict);
		strict.setOpaque(false);
		add(Row("검증 기준", strict));
		add(Hint("기본은 내부 콘텐츠를 비교합니다. 엄격 검증은 전체 JAR의 SHA-256까지 비교합니다."));
	}

	private static JPanel Row(String name, JComponent field) {
		JPanel line = new JPanel(new BorderLayout(12, 0));
		line.setOpaque(false);
		JLabel label = Label(name, 13, INK, true);
		label.setPreferredSize(new Dimension(145, 30));
		label.setLabelFor(field);
		line.add(label, BorderLayout.WEST);
		line.add(field);
		return line;
	}

	private static JLabel Hint(String text) {
		return Label(text, 13, MUTED, false);
	}

	private JPanel Directory(String title, JTextField field) {
		JPanel line = new JPanel(new BorderLayout(6, 0));
		line.setOpaque(false);
		JButton select = new JButton("찾아보기…");
		select.getAccessibleContext().setAccessibleName(title + " 찾아보기");
		select.addActionListener(e -> {
			Path dir = DirectoryDialog.Select(SwingUtilities.getWindowAncestor(field), title, field.getText().trim());
			if (dir != null) {
				field.setText(dir.toString());
				field.setToolTipText(dir.toString());
				field.setCaretPosition(field.getText().length());
			}
		});
		line.add(field);
		line.add(select, BorderLayout.EAST);
		return line;
	}
}
