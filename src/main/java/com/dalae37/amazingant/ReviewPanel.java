package com.dalae37.amazingant;

import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import javax.swing.*;
import javax.swing.text.*;

import static com.dalae37.amazingant.Appearance.*;

@SuppressWarnings("serial")
final class ReviewPanel extends JPanel {
	private static final long serialVersionUID = 1L;
	static final Color REQUIRED = new Color(0xA53120), CHECK = new Color(0x885000);
	static final Color RED = new Color(0xFFEDE8), AMBER = new Color(0xFFF3D6);
	private static final int PAGE = 25;
	private final Project project;
	private final List<String> items;
	private final int required;
	private final JButton before = new JButton("이전"), next = new JButton("다음");
	private final JLabel page = Label("", 13, MUTED, false);
	private int start;
	final JLabel title;
	final JTextPane text = new JTextPane() {
		private static final long serialVersionUID = 1L;
		@Override
		public boolean getScrollableTracksViewportWidth() {
			return true;
		}
	};

	ReviewPanel(Project p) {
		super(new BorderLayout());
		project = p;
		items = new ArrayList<>(p.Required());
		required = items.size();
		items.addAll(p.warnings);
		boolean blocked = required > 0;
		boolean failed = !p.skipped && !p.verified && !p.reason.isEmpty();
		Color color = blocked || failed ? REQUIRED : CHECK;
		JPanel top = Bar(blocked || failed ? RED : AMBER, 13, 16);
		((BorderLayout)top.getLayout()).setVgap(7);
		String heading, note;
		if (blocked) {
			heading = "수정 필요 " + required + "건  ·  전환 보류" + (p.warnings.isEmpty() ? "" : "     확인 권장 " + p.warnings.size() + "건");
			note = p.review.isEmpty() ? "소스 인코딩 열에서 변경을 눌러 파일 인코딩을 확인하세요."
					: "수정 필요 항목을 해결한 뒤 폴더 선택에서 같은 폴더를 다시 선택하세요.";
		} else if (p.forced) {
			heading = "강제 전환 완료  ·  검증 미통과";
			note = "아래 항목은 전환 전 분석 결과입니다. 기존 설정은 Ant 백업에서 확인하세요.";
		} else if (p.appliedPath != null) {
			heading = "적용 완료  ·  전환 전 확인 항목";
			note = "기존 설정은 Ant 백업에서 확인하세요.";
		} else if (p.skipAnt) {
			heading = "검증 생략  ·  삭제 작업 포함";
			note = "삭제 작업이 없는 Ant Target을 선택하거나 강제 전환 전에 아래 내용을 확인하세요.";
		} else if (failed) {
			heading = "검증 미통과" + (p.warnings.isEmpty() ? "" : "  ·  확인 권장 " + p.warnings.size() + "건");
			note = p.result == null ? "실패 사유와 빌드 로그를 확인하세요. 의존성을 수정했다면 같은 폴더를 다시 선택하세요."
					: "JAR 비교와 불일치 파일 탭에서 차이를 확인하세요.";
		} else {
			heading = "확인 권장 " + items.size() + "건  ·  " + (p.verified ? "검증 통과" : p.skipped ? "검증 생략" : "빌드 가능");
			note = p.verified ? "빌드에 사용되지 않은 설정이라도 실행할 때 필요한지 확인하세요."
					: "빌드에 필요한 항목만 수정하세요. 사용 여부를 모르면 먼저 ‘Ant와 Gradle 빌드 후 비교’를 실행하세요.";
		}
		title = Label(heading, 16, color, true);
		top.add(title, BorderLayout.NORTH);
		top.add(Label(note, 13, INK, false));
		add(top, BorderLayout.NORTH);

		text.setEditable(false);
		text.setFont(ScreenFont.REGULAR);
		text.setMargin(new Insets(12, 16, 12, 16));
		text.setBackground(Color.WHITE);
		text.getAccessibleContext().setAccessibleName("검토 항목별 위치와 원인, 수정 방법");
		JScrollPane scroll = new JScrollPane(text);
		scroll.setPreferredSize(new Dimension(740, 360));
		scroll.setBorder(BorderFactory.createMatteBorder(1, 0, 1, 0, LINE));
		add(scroll);
		// 의존성이 많은 프로젝트도 한 번에 화면에 그리는 항목 수를 제한
		if (items.size() > PAGE) {
			before.addActionListener(e -> Show(start - PAGE));
			next.addActionListener(e -> Show(start + PAGE));
			JPanel footer = Bar(SURFACE, 5, 12);
			footer.add(Group(Box.createHorizontalGlue(), before, page, next));
			add(footer, BorderLayout.SOUTH);
		}
		Show(0);
	}

	private void Append(String value, Color color, boolean bold) {
		SimpleAttributeSet style = new SimpleAttributeSet();
		StyleConstants.setForeground(style, color);
		StyleConstants.setBold(style, bold);
		StyledDocument doc = text.getStyledDocument();
		try {
			doc.insertString(doc.getLength(), Safe.Redact(value), style);
		} catch (BadLocationException e) {
			throw new IllegalStateException(e);
		}
	}

	private void Show(int offset) {
		start = offset;
		int end = Math.min(start + PAGE, items.size());
		before.setEnabled(start > 0);
		next.setEnabled(end < items.size());
		page.setText((start + 1) + "–" + end + " / " + items.size());
		text.setText("");
		if (start == 0 && !project.reason.isEmpty() && !project.reason.equals(project.Review())) {
			Append(project.reason + "\n\n", project.skipped ? CHECK : REQUIRED, true);
		}
		for (int i = start; i < end; i++) {
			boolean blocked = i < required;
			Color color = blocked ? REQUIRED : CHECK;
			String message = items.get(i);
			Project.Guidance item = project.guidance.get(message);
			Append((i + 1) + ".  " + (blocked ? "수정 필요" : "확인 권장") + "     ", color, true);
			if (item == null) {
				Append(message + "\n\n", INK, false);
				continue;
			}
			Append(item.location + "\n", INK, true);
			Append("원인     ", MUTED, true);
			Append(item.reason + "\n", INK, false);
			Append(blocked ? "수정 방법     " : "확인 방법     ", color, true);
			Append(item.fix + "\n\n", INK, blocked);
		}
		if (project.appliedPath == null && !items.isEmpty() && required == 0 && !project.skipAnt) {
			Append("설정이나 JAR을 수정한 뒤에는 폴더 선택에서 같은 폴더를 다시 선택하세요.\n", ACCENT, true);
		}
		if (project.Forceable()) {
			Append("강제 전환해도 누락된 의존성은 자동으로 복구되지 않습니다. 빌드 또는 실행이 실패할 수 있습니다.\n", REQUIRED, true);
		}
		if (project.appliedPath != null || project.backupPath != null || !project.applied.equals("대기")) {
			Append("\n" + project.ApplyDetail(), MUTED, false);
		}
		SimpleAttributeSet paragraph = new SimpleAttributeSet();
		StyleConstants.setLineSpacing(paragraph, .22f);
		StyleConstants.setRightIndent(paragraph, 14f);
		text.getStyledDocument().setParagraphAttributes(0, text.getDocument().getLength(), paragraph, false);
		text.setCaretPosition(0);
	}
}
