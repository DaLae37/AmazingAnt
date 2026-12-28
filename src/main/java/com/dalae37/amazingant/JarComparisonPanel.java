package com.dalae37.amazingant;

import java.awt.*;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.*;
import javax.swing.filechooser.FileNameExtensionFilter;

import static com.dalae37.amazingant.Appearance.*;

final class JarComparisonPanel extends JPanel {
	private static final long serialVersionUID = 1L;
	private static final Color ERROR = new Color(0xAE3C23);
	final JTextField left = new JTextField(), right = new JTextField();
	final JButton chooseLeft = new JButton("파일 선택"), chooseRight = new JButton("파일 선택");
	final JButton run = new JButton("비교 실행"), clear = new JButton("초기화");
	final JLabel status = Label("", 17, INK, true);
	final JTextArea hashes = Text(), differences = Text(), packaging = Text(), files = Text(), encodings = Text();
	final JTabbedPane details = new JTabbedPane();
	private final JLabel criteria = Label("", 13, MUTED, false);
	private final JLabel hint = Label("", 14, MUTED, false);
	private final JPanel result = new JPanel(new BorderLayout(0, 10));
	private final JPanel body = Bar(SURFACE, 18, 22);
	private final CardLayout cards = new CardLayout();
	private final JProgressBar progress = new JProgressBar();
	private transient SwingWorker<Comparison.Result, Void> worker;
	private transient Comparison.Result comparison;
	private boolean strict;
	private File directory = new File(System.getProperty("user.dir"));

	JarComparisonPanel() {
		super(new BorderLayout());
		JPanel form = Bar(Color.WHITE, 18, 22);
		JPanel paths = new JPanel(new GridLayout(2, 1, 0, 10));
		paths.setOpaque(false);
		paths.add(Row("기준 JAR", left, chooseLeft));
		paths.add(Row("비교 JAR", right, chooseRight));
		form.add(paths, BorderLayout.CENTER);
		JPanel actions = Bar(Color.WHITE, 0, 0);
		actions.setBorder(new EmptyBorder(14, 0, 0, 0));
		actions.add(criteria, BorderLayout.CENTER);
		Style(clear, Color.WHITE);
		Style(run, ACCENT);
		clear.addActionListener(e -> {
			left.setText("");
			right.setText("");
			left.requestFocusInWindow();
		});
		run.addActionListener(e -> {
			if (Busy()) {
				Cancel();
			} else {
				Compare();
			}
		});
		actions.add(Group(clear, run), BorderLayout.EAST);
		form.add(actions, BorderLayout.SOUTH);
		add(form, BorderLayout.NORTH);

		JPanel heading = Bar(SURFACE, 0, 0);
		heading.setBorder(new EmptyBorder(0, 0, 12, 0));
		heading.add(status, BorderLayout.CENTER);
		ProgressStyle(progress);
		progress.setStringPainted(false);
		heading.add(progress, BorderLayout.EAST);
		body.add(heading, BorderLayout.NORTH);
		result.setOpaque(false);
		hashes.setLineWrap(true);
		hashes.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE), new EmptyBorder(10, 14, 10, 14)));
		result.add(hashes, BorderLayout.NORTH);
		details.addTab("불일치 내역", new JScrollPane(differences));
		details.addTab("압축 및 빌드 정보", new JScrollPane(packaging));
		details.addTab("일치 파일", new JScrollPane(files));
		details.addTab(Comparison.ENCODING, new JScrollPane(encodings));
		result.add(details, BorderLayout.CENTER);
		hint.setHorizontalAlignment(SwingConstants.CENTER);
		hint.setOpaque(true);
		hint.setBackground(Color.WHITE);
		hint.setBorder(BorderFactory.createLineBorder(LINE));
		JPanel content = new JPanel(cards);
		content.setOpaque(false);
		content.add(hint, "hint");
		content.add(result, "result");
		body.add(content, BorderLayout.CENTER);
		add(body, BorderLayout.CENTER);
		Criteria(false);
		Reset();
	}

	private static JTextArea Text() {
		JTextArea area = new JTextArea();
		area.setEditable(false);
		area.setForeground(INK);
		area.setMargin(new Insets(12, 16, 12, 16));
		return area;
	}

	private JPanel Row(String name, JTextField path, JButton select) {
		JPanel line = Bar(Color.WHITE, 0, 0);
		JLabel label = Label(name, 13, INK, true);
		label.setLabelFor(path);
		line.add(label, BorderLayout.WEST);
		path.setToolTipText("JAR 파일 경로를 입력하거나 파일 선택을 누르세요.");
		path.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE), new EmptyBorder(5, 10, 5, 10)));
		path.getDocument().addDocumentListener(new DocumentListener() {
			public void insertUpdate(DocumentEvent e) { Reset(); }
			public void removeUpdate(DocumentEvent e) { Reset(); }
			public void changedUpdate(DocumentEvent e) { Reset(); }
		});
		path.addActionListener(e -> {
			if (run.isEnabled() && !Busy()) {
				run.doClick();
			}
		});
		line.add(path, BorderLayout.CENTER);
		Style(select, Color.WHITE);
		select.getAccessibleContext().setAccessibleName(name + " 파일 선택");
		select.addActionListener(e -> {
			JFileChooser picker = new JFileChooser(directory);
			picker.setDialogTitle(name + " 선택");
			picker.setAcceptAllFileFilterUsed(false);
			picker.setFileFilter(new FileNameExtensionFilter("JAR 파일", "jar"));
			if (picker.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
				directory = picker.getCurrentDirectory();
				path.setText(picker.getSelectedFile().getAbsolutePath());
				path.setCaretPosition(path.getText().length());
			}
		});
		line.add(select, BorderLayout.EAST);
		return line;
	}

	void Criteria(boolean strict) {
		this.strict = strict;
		criteria.setText(strict ? "엄격 검증  ·  전체 JAR의 SHA-256까지 같아야 합니다."
				: "일반 검증  ·  압축 방식, 빌드 시간과 Java 소스의 인코딩 차이는 따로 표시합니다.");
		if (comparison != null) {
			Verdict();
		}
	}

	private void Verdict() {
		boolean success = comparison.Success(strict);
		status.setText((success ? "검증 성공" : "검증 실패") + "   ·   " + comparison.Status()
				+ (!success && comparison.types.isEmpty() ? "  (전체 SHA-256 다름)" : ""));
		status.setForeground(success ? ACCENT : ERROR);
	}

	private void Reset() {
		if (comparison != null) {
			comparison = null;
			for (JTextArea area : new JTextArea[]{hashes, differences, packaging, files, encodings}) {
				area.setText("");
			}
		}
		boolean a = !left.getText().trim().isEmpty(), b = !right.getText().trim().isEmpty();
		run.setEnabled(a && b);
		clear.setEnabled(a || b);
		Highlight(chooseLeft, !a);
		Highlight(chooseRight, a && !b);
		status.setForeground(INK);
		status.setText("비교 결과");
		progress.setVisible(false);
		hint.setText(!a ? "먼저 기준 JAR 파일을 선택하세요." : !b ? "비교할 JAR 파일을 선택하세요."
				: "두 파일을 확인하고 비교 실행을 누르세요.");
		cards.show(hint.getParent(), "hint");
	}

	boolean Busy() {
		return worker != null;
	}

	private void Running(boolean value) {
		left.setEditable(!value);
		right.setEditable(!value);
		chooseLeft.setEnabled(!value);
		chooseRight.setEnabled(!value);
		clear.setEnabled(!value);
		progress.setIndeterminate(value);
		progress.setVisible(value);
		run.setText(value ? "작업 취소" : "비교 실행");
	}

	void Cancel() {
		if (worker != null) {
			SwingWorker<?, ?> current = worker;
			worker = null;
			current.cancel(true);
			Running(false);
			Reset();
			status.setText("비교 취소됨");
		}
	}

	private void Compare() {
		String first = left.getText().trim(), second = right.getText().trim();
		Reset();
		Running(true);
		status.setText("비교 중…");
		hint.setText("두 JAR의 SHA-256과 내부 파일을 확인하고 있습니다.");
		worker = new SwingWorker<Comparison.Result, Void>() {
			private String changes, info, matches, sources;

			protected Comparison.Result doInBackground() throws IOException {
				Comparison.Result value = Comparison.Compare(Paths.get(first), Paths.get(second));
				Safe.Check();
				changes = Safe.Redact(String.join("\n\n", value.differences)).replace(" → ", "\n     →  ");
				info = Safe.Redact(String.join("\n", value.packaging));
				sources = Safe.Redact(String.join("\n\n", value.encodings)).replace("  |  ", "\n     ");
				matches = Safe.Redact(String.join("\n", value.files));
				return value;
			}

			protected void done() {
				// 취소한 작업의 결과가 새 비교 화면에 표시되지 않도록 확인
				if (worker != this) {
					return;
				}
				worker = null;
				Running(false);
				try {
					comparison = get();
					Verdict();
					hashes.setText("기준 SHA-256    " + comparison.left + "\n비교 SHA-256    " + comparison.right
							+ "\n컴파일 클래스패스    " + comparison.classpath);
					differences.setText(changes.isEmpty() ? "불일치 내역이 없습니다." : changes);
					packaging.setText(info.isEmpty() ? "압축 및 빌드 정보 차이가 없습니다." : info);
					encodings.setText(sources.isEmpty() ? "소스 인코딩 차이가 없습니다." : sources);
					files.setText(matches.isEmpty() ? "일치하는 파일이 없습니다." : matches);
					for (JTextArea area : new JTextArea[]{hashes, differences, packaging, files, encodings}) {
						area.setCaretPosition(0);
					}
					details.setTitleAt(0, "불일치 내역 (" + comparison.differences.size() + ")");
					details.setTitleAt(2, "일치 파일 (" + comparison.files.size() + ")");
					details.setTitleAt(3, Comparison.ENCODING + " (" + comparison.encodings.size() + ")");
					details.setSelectedIndex(!changes.isEmpty() ? 0 : !sources.isEmpty() ? 3 : !info.isEmpty() ? 1 : 2);
					cards.show(result.getParent(), "result");
				} catch (InterruptedException | ExecutionException e) {
					status.setForeground(ERROR);
					status.setText("검증 불가");
					hint.setText("파일을 확인하세요.  " + Safe.Redact(e.getCause() == null ? e.getMessage() : e.getCause().getMessage()));
				}
			}
		};
		worker.execute();
	}
}
