package com.dalae37.amazingant;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.*;
import javax.swing.text.BadLocationException;

import static com.dalae37.amazingant.Appearance.*;

@SuppressWarnings("serial")
public final class AmazingAnt extends JFrame {
	private static final long serialVersionUID = 1L;
	private static final String[] HEADERS = {"선택", "프로젝트명", "분석 상태", "라이브러리", "Ant 빌드", "Gradle 빌드",
			"결과물 비교", "적용 상태", "소스 인코딩"};
	private static final int ANALYSIS = 2, ENCODING = 8;
	private static final String[] FILTERS = {"전체 상태", "분석 완료", "수정 필요", "충돌 있음", "검증 성공", "검증 실패",
			"검증 안 함", "적용 완료", "적용 보류", "바이너리 동일", "내부 콘텐츠 동일", "클래스 불일치",
			"리소스 불일치", "Manifest 불일치", "라이브러리 불일치", "소스 불일치", "검증 불가", Comparison.ENCODING,
			"IDE JAR 추가", "확인 권장", "강제 전환 대상", "강제 전환 완료", "인코딩 확인"};

	final Project.Options options = new Project.Options();
	private final UserSettings saved;
	private final CardLayout cards = new CardLayout();
	private final JPanel pages = new JPanel(cards);
	final JarComparisonPanel jars = new JarComparisonPanel();
	private final JPopupMenu rowMenu = new JPopupMenu();
	final JMenuItem encodingMenu;
	final JTextField root = new JTextField(), search = new JTextField();
	final JCheckBox all = new JCheckBox("전체 선택");
	final JComboBox<Project.Mode> mode = new JComboBox<>(Project.Mode.values());
	final JCheckBox clean = new JCheckBox("Clean Project");
	private final JLabel modeHint = Label("", 13, MUTED, false);
	final JComboBox<String> filter = new JComboBox<>(FILTERS);
	final JTextArea log = new JTextArea(7, 70);
	final JProgressBar progress = new JProgressBar();
	final JLabel counts = new JLabel("성공 0건   실패 0건"), current = new JLabel("폴더 선택 대기");
	final List<Project> projects = new ArrayList<>();
	final List<JComponent> controls = new ArrayList<>();
	final Model model = new Model();
	final JTable table = new JTable(model) {
		@Override
		protected void paintComponent(Graphics g) {
			super.paintComponent(g);
			if (getRowCount() == 0 && getHeight() > 60) {
				String text = projects.isEmpty() ? (root.getText().isEmpty() ? "폴더 선택을 눌러 build.xml이 있는 프로젝트를 찾으세요."
						: "프로젝트가 없습니다. 폴더를 다시 선택하세요.") : "조건에 맞는 프로젝트가 없습니다.";
				if (busy && projects.isEmpty()) {
					text = current.getText() + " 중…";
				}
				g.setColor(MUTED);
				g.drawString(text, Math.max(12, (getWidth() - g.getFontMetrics().stringWidth(text)) / 2), getHeight() / 2);
			}
		}
	};
	final TableRowSorter<Model> sorter = new TableRowSorter<>(model);
	final JButton cancel = new JButton("작업 취소");
	private final JLabel total = Label("", 13, MUTED, false);
	private final JLabel subtitle = Label("", 13, new Color(0xCCDED6), false);
	final JButton folder = Button("폴더 선택", this::ChooseProject);
	final JButton verify = Button("변환 및 검증", this::Verify);
	final JButton apply = Button("프로젝트 적용", () -> ApplySelected(false));
	final JButton force = Button("강제 전환", () -> ApplySelected(true));
	private final JButton report = Button("보고서 저장", this::Save);
	final JButton compare = Button("JAR 비교", this::Compare);
	final JButton settings = Button("설정", this::Settings);
	private volatile Thread running;
	private volatile boolean stopping;
	boolean busy;
	private int success, failure;

	public static void main(String[] args) {
		System.setProperty("apple.awt.application.name", "AmazingAnt");
		SwingUtilities.invokeLater(() -> {
			Configure();
			new AmazingAnt().setVisible(true);
		});
	}

	private final class Model extends AbstractTableModel {
		private static final long serialVersionUID = 1L;
		public int getRowCount() {
			return projects.size();
		}
		public int getColumnCount() {
			return HEADERS.length;
		}
		public String getColumnName(int col) {
			return HEADERS[col];
		}
		public Class<?> getColumnClass(int col) {
			return col == 0 ? Boolean.class : col == 3 ? Integer.class : String.class;
		}
		public boolean isCellEditable(int row, int col) {
			return !busy && col == 0;
		}
		public Object getValueAt(int row, int col) {
			Project p = projects.get(row);
			switch (col) {
				case 0: return p.checked;
				case 1: return p.name;
				case ANALYSIS: return p.Analysis();
				case 3: return p.libraries.size();
				case 4: return p.ant;
				case 5: return p.gradle;
				case 6: return p.Status() + (p.reason.startsWith("엄격") ? " (엄격 실패)" : "");
				case 7: return p.applied;
				default:
					return p.charset.target + (!p.charset.errors.isEmpty() ? " · 검토" :
							p.charset.changes.isEmpty() ? "" : (p.appliedPath == null ? " · 변환 " : " · 완료 ") + p.charset.changes.size() + "개");
			}
		}
		public void setValueAt(Object value, int row, int col) {
			projects.get(row).checked = Boolean.TRUE.equals(value);
			fireTableCellUpdated(row, col);
			Count();
		}
	}

	private static boolean NeedsReview(Project p) {
		return !p.Analyzed() || !p.warnings.isEmpty();
	}

	private boolean CanChangeEncoding(Project p) {
		return !busy && p.appliedPath == null && p.review.isEmpty();
	}

	private final class EncodingCell extends JPanel implements TableCellRenderer {
		private final JLabel value = new JLabel();
		private final JButton change = new JButton("변경");

		EncodingCell() {
			super(new BorderLayout(6, 0));
			setBorder(new EmptyBorder(4, 5, 4, 8));
			value.putClientProperty("html.disable", true);
			Style(change, ACCENT);
			change.setBorder(new EmptyBorder(4, 12, 4, 12));
			add(value);
			add(change, BorderLayout.EAST);
		}

		@Override
		public Component getTableCellRendererComponent(JTable grid, Object text, boolean selected, boolean focus, int row, int col) {
			Project p = projects.get(grid.convertRowIndexToModel(row));
			boolean enabled = CanChangeEncoding(p);
			setBackground(selected ? grid.getSelectionBackground() : grid.getBackground());
			value.setText(text.toString());
			value.setForeground(p.charset.errors.isEmpty() && p.charset.changes.isEmpty() ? INK : new Color(174, 60, 35));
			change.setEnabled(enabled);
			setToolTipText(Safe.Redact(p.charset.Status() + (enabled ? "  ·  클릭하여 인코딩 변경" : "")));
			return this;
		}
	}

	private JButton Button(String label, Runnable action) {
		JButton button = new JButton(label);
		Style(button, Color.WHITE);
		button.addActionListener(e -> {
			try {
				action.run();
			} catch (RuntimeException error) {
				Message(Safe.Error(error));
			}
		});
		controls.add(button);
		return button;
	}

	private JPanel Header() {
		JPanel header = Bar(DARK, 14, 22);
		subtitle.setBorder(new EmptyBorder(0, 8, 0, 0));
		header.add(Group(Brand(this), subtitle), BorderLayout.WEST);
		compare.setToolTipText("프로젝트 없이 두 JAR을 비교하는 화면을 엽니다.");
		Style(settings, DARK);
		Style(compare, DARK);
		header.add(Group(compare, settings), BorderLayout.EAST);
		return header;
	}

	private void PathField(JTextField field, Runnable select) {
		field.setEditable(false);
		field.setFont(field.getFont().deriveFont(14f));
		field.setBackground(SURFACE);
		field.setForeground(INK);
		field.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE), new EmptyBorder(5, 10, 5, 10)));
		field.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		field.addComponentListener(new ComponentAdapter() {
			@Override
			public void componentResized(ComponentEvent e) {
				field.setScrollOffset(field.getHorizontalVisibility().getMaximum());
			}
		});
		field.addMouseListener(new MouseAdapter() {
			@Override
			public void mouseClicked(MouseEvent e) {
				if (!busy && SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 1) {
					select.run();
				}
			}
		});
	}

	private JPanel ProjectTools() {
		JPanel tools = new JPanel(new GridLayout(2, 1, 0, 10));
		tools.setBackground(Color.WHITE);
		tools.setBorder(new EmptyBorder(14, 22, 14, 22));
		JPanel directory = Bar(Color.WHITE, 0, 0);
		JLabel folderLabel = Label("프로젝트 폴더", 13, INK, true);
		folderLabel.setLabelFor(root);
		directory.add(folderLabel, BorderLayout.WEST);
		PathField(root, this::ChooseProject);
		root.setToolTipText("클릭하여 프로젝트 디렉터리 선택");
		folder.setToolTipText("폴더를 선택하면 하위 프로젝트를 자동 분석합니다. 같은 폴더를 다시 선택하면 새로 분석합니다.");
		directory.add(root, BorderLayout.CENTER);
		directory.add(folder, BorderLayout.EAST);
		tools.add(directory);

		JPanel verification = Bar(Color.WHITE, 0, 0);
		JLabel modeLabel = Label("검증 방식", 13, INK, true);
		modeLabel.setPreferredSize(folderLabel.getPreferredSize());
		modeLabel.setLabelFor(mode);
		// Windows에서 콤보 상자의 화살표가 검증 방식 이름을 가리지 않도록 여백 확보
		Dimension modeSize = mode.getPreferredSize();
		modeSize.width = Math.max(modeSize.width, mode.getFontMetrics(mode.getFont()).stringWidth(Project.Mode.BUILD.toString()) + 52);
		mode.setPreferredSize(modeSize);
		mode.getAccessibleContext().setAccessibleName("검증 방식");
		clean.setOpaque(false);
		clean.setForeground(INK);
		clean.addActionListener(e -> ChangeMode());
		verification.add(Group(modeLabel, mode, clean), BorderLayout.WEST);
		verification.add(modeHint);
		force.setForeground(new Color(174, 60, 35));
		verification.add(Group(verify, apply, force), BorderLayout.EAST);
		tools.add(verification);
		return tools;
	}

	private JPanel ListTools() {
		JPanel bar = Bar(SURFACE, 10, 0);
		all.setOpaque(false);
		all.setForeground(INK);
		Dimension width = all.getPreferredSize();
		width.width += 20;
		all.setPreferredSize(width);
		all.setMaximumSize(width);
		total.setBorder(new EmptyBorder(0, 0, 0, 6));
		all.setToolTipText("필터로 가려진 프로젝트를 포함해 전체 선택 또는 해제");
		all.addActionListener(e -> Select(all.isSelected()));
		bar.add(Group(Label("프로젝트 목록", 15, INK, true), all, total), BorderLayout.WEST);
		JLabel label = Label("검색", 13, MUTED, false);
		label.setLabelFor(search);
		search.setToolTipText("프로젝트명 또는 경로 검색");
		search.setPreferredSize(new Dimension(175, 30));
		search.setMaximumSize(search.getPreferredSize());
		search.setMinimumSize(new Dimension(60, 30));
		filter.setMaximumSize(filter.getPreferredSize());
		filter.getAccessibleContext().setAccessibleName("상태 필터");
		report.setToolTipText("전체 프로젝트의 결과 보고서 저장");
		bar.add(Group(Box.createHorizontalGlue(), label, search, filter, report), BorderLayout.CENTER);
		return bar;
	}

	private JMenuItem Menu(String name, Runnable job) {
		JMenuItem item = new JMenuItem(name);
		item.addActionListener(e -> {
			if (!busy) {
				job.run();
			}
		});
		rowMenu.add(item);
		return item;
	}

	private void ChooseProject() {
		String previous = root.getText().isEmpty() ? saved.ProjectFolder() : root.getText();
		Path path = DirectoryDialog.Select(this, "프로젝트 디렉터리 선택", previous);
		if (path == null) {
			return;
		}
		root.setText(path.toString());
		if (!previous.equals(root.getText())) {
			SaveSettings();
		}
		root.setToolTipText(path.toString());
		root.setCaretPosition(root.getText().length());
		Analyze();
	}

	AmazingAnt() {
		this(Paths.get(System.getProperty("user.home"), ".amazingant", "settings.properties"));
	}

	AmazingAnt(Path settingsFile) {
		super("AmazingAnt  ·  " + (BundledTools.INCLUDED ? "Ant·Gradle 내장판" : "Ant·Gradle 비내장판"));
		saved = new UserSettings(settingsFile);
		setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
		addWindowListener(new WindowAdapter() {
			public void windowClosing(WindowEvent e) {
				if (busy) {
					Cancel();
				} else {
					jars.Cancel();
					dispose();
				}
			}
		});
		add(Header(), BorderLayout.NORTH);
		JPanel home = new JPanel(new BorderLayout());
		home.add(ProjectTools(), BorderLayout.NORTH);
		JPanel center = new JPanel(new BorderLayout());
		center.setBackground(SURFACE);
		center.add(ListTools(), BorderLayout.NORTH);
		table.setRowSorter(sorter);
		table.setRowHeight(36);
		table.setForeground(INK);
		table.setBackground(Color.WHITE);
		table.setSelectionBackground(new Color(0xDDF2E4));
		table.setSelectionForeground(INK);
		table.setGridColor(new Color(0xEEF2F0));
		table.setShowHorizontalLines(true);
		table.getTableHeader().setReorderingAllowed(false);
		table.getTableHeader().setPreferredSize(new Dimension(0, 34));
		table.getTableHeader().setFont(ScreenFont.BOLD);
		table.getTableHeader().setDefaultRenderer(new Heading());
		table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		table.setShowVerticalLines(false);
		table.setFillsViewportHeight(true);
		table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
		int[] widths = {48, 154, 115, 88, 94, 103, 173, 147, 205};
		for (int i = 0; i < widths.length; i++) {
			TableColumn column = table.getColumnModel().getColumn(i);
			column.setPreferredWidth(widths[i]);
			column.setMinWidth(i == 0 ? 46 : Math.min(86, widths[i]));
			if (i == 0) {
				column.setMaxWidth(54);
			} else if (i == ANALYSIS) {
				column.setMinWidth(107);
			} else if (i == ENCODING) {
				column.setMinWidth(186);
				column.setCellRenderer(new EncodingCell());
			}
		}
		DefaultTableCellRenderer number = new DefaultTableCellRenderer();
		number.setHorizontalAlignment(SwingConstants.CENTER);
		table.setDefaultRenderer(Integer.class, number);
		table.setDefaultRenderer(String.class, new DefaultTableCellRenderer() {
			private static final long serialVersionUID = 1L;
			@Override
			public Component getTableCellRendererComponent(JTable grid, Object value, boolean selected, boolean focus, int row, int col) {
				putClientProperty("html.disable", true);
				super.getTableCellRendererComponent(grid, value, selected, focus, row, col);
				setBorder(new EmptyBorder(0, 5, 0, 5));
				Project p = projects.get(grid.convertRowIndexToModel(row));
				int column = grid.convertColumnIndexToModel(col);
				String detail = p.root + "  " + value + "  " + p.reason;
				if (column == ANALYSIS && NeedsReview(p)) {
					boolean blocked = !p.Analyzed();
					setFont(ScreenFont.BOLD);
					setForeground(blocked ? ReviewPanel.REQUIRED : ReviewPanel.CHECK);
					setBackground(blocked ? ReviewPanel.RED : ReviewPanel.AMBER);
					setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 3, 0, 0, getForeground()),
							new EmptyBorder(0, 7, 0, 3)));
					setToolTipText(blocked ? "클릭하여 전환을 막는 항목과 수정 방법 확인" : "클릭하여 확인이 필요한 설정과 조치 방법 보기");
					return this;
				}
				if (column == 7) {
					detail = p.ApplyDetail();
				}
				setToolTipText(Safe.Redact(detail));
				if (!selected) {
					setBackground(Color.WHITE);
					String text = value.toString();
					setForeground(text.matches(".*(실패|불일치|보류|검토|검증 불가|주의|강제 전환).*") ? new Color(174, 60, 35)
							: text.matches(".*(동일|성공|적용 완료).*") ? ACCENT : INK);
				}
				return this;
			}
		});
		// 검토 항목과 소스 인코딩은 해당 칸을 한 번 눌러 확인
		MouseAdapter cells = new MouseAdapter() {
			public void mouseMoved(MouseEvent e) {
				int row = table.rowAtPoint(e.getPoint());
				int col = table.columnAtPoint(e.getPoint());
				Project p = row < 0 ? null : projects.get(table.convertRowIndexToModel(row));
				boolean active = !busy && p != null && (col == ENCODING && CanChangeEncoding(p) || col == ANALYSIS && NeedsReview(p));
				table.setCursor(active ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
			}
			public void mouseExited(MouseEvent e) {
				table.setCursor(Cursor.getDefaultCursor());
			}
			public void mouseClicked(MouseEvent e) {
				int col = table.columnAtPoint(e.getPoint());
				int row = table.rowAtPoint(e.getPoint());
				if (busy || !SwingUtilities.isLeftMouseButton(e) || row < 0 || col <= 0) {
					return;
				}
				if (col == ENCODING && e.getClickCount() == 1 && CanChangeEncoding(projects.get(table.convertRowIndexToModel(row)))) {
					table.setRowSelectionInterval(row, row);
					Encoding();
				} else if (col == ANALYSIS && e.getClickCount() == 1 && NeedsReview(projects.get(table.convertRowIndexToModel(row)))) {
					table.setRowSelectionInterval(row, row);
					Detail();
				} else if (e.getClickCount() == 2) {
					Detail();
				}
			}
		};
		table.addMouseListener(cells);
		table.addMouseMotionListener(cells);
		Menu("상세 보기", this::Detail);
		encodingMenu = Menu("소스 인코딩 설정…", this::Encoding);
		table.addMouseListener(new MouseAdapter() {
			private void Popup(MouseEvent e) {
				int row = table.rowAtPoint(e.getPoint());
				if (e.isPopupTrigger() && !busy && row >= 0) {
					table.setRowSelectionInterval(row, row);
					Project p = projects.get(table.convertRowIndexToModel(row));
					encodingMenu.setEnabled(CanChangeEncoding(p));
					rowMenu.show(table, e.getX(), e.getY());
				}
			}
			public void mousePressed(MouseEvent e) { Popup(e); }
			public void mouseReleased(MouseEvent e) { Popup(e); }
		});
		table.registerKeyboardAction(e -> {
			if (!busy && table.getSelectedRow() >= 0) {
				if (table.getColumnModel().getSelectionModel().getLeadSelectionIndex() == ENCODING) {
					Encoding();
				} else {
					Detail();
				}
			}
		}, KeyStroke.getKeyStroke("ENTER"), JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
		JScrollPane list = new JScrollPane(table);
		list.setBorder(BorderFactory.createLineBorder(LINE));
		list.getViewport().setBackground(Color.WHITE);
		center.add(list);
		search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
			public void insertUpdate(javax.swing.event.DocumentEvent e) { Filter(); }
			public void removeUpdate(javax.swing.event.DocumentEvent e) { Filter(); }
			public void changedUpdate(javax.swing.event.DocumentEvent e) { Filter(); }
		});
		filter.addActionListener(e -> Filter());
		cancel.setEnabled(false);
		cancel.addActionListener(e -> Cancel());
		controls.addAll(Arrays.asList(table, search, filter, all, root, mode, clean));
		Style(cancel, Color.WHITE);
		cancel.setVisible(false);
		ProgressStyle(progress);
		JPanel bottom = new JPanel(new BorderLayout());
		bottom.setBackground(SURFACE);
		JPanel status = Bar(SURFACE, 8, 0);
		status.setPreferredSize(new Dimension(0, 50));
		status.add(Group(Label("실행 로그", 14, INK, true), progress), BorderLayout.WEST);
		current.setForeground(MUTED);
		counts.setForeground(INK);
		counts.setBorder(new EmptyBorder(0, 0, 0, 6));
		status.add(current, BorderLayout.CENTER);
		status.add(Group(counts, cancel), BorderLayout.EAST);
		bottom.add(status, BorderLayout.NORTH);
		log.setEditable(false);
		log.setBackground(new Color(0x142B25));
		log.setForeground(new Color(0xE1F0E6));
		log.setMargin(new Insets(10, 12, 10, 12));
		JScrollPane output = new JScrollPane(log);
		output.setBorder(null);
		bottom.add(output);
		bottom.setMinimumSize(new Dimension(0, 142));
		JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, center, bottom);
		split.setResizeWeight(0.9);
		split.setBorder(null);
		split.setDividerSize(6);
		JPanel body = Bar(SURFACE, 0, 22);
		body.setBorder(new EmptyBorder(0, 22, 16, 22));
		body.add(split);
		home.add(body, BorderLayout.CENTER);
		pages.add(home, "projects");
		pages.add(jars, "jars");
		add(pages, BorderLayout.CENTER);
		Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
		setSize(Math.min(1260, screen.width - 40), Math.min(810, screen.height - 65));
		setMinimumSize(new Dimension(Math.min(980, getWidth()), Math.min(590, getHeight())));
		setLocationRelativeTo(null);
		split.setDividerLocation(0.70);
		try {
			saved.Load(options);
		} catch (IOException | RuntimeException e) {
			Log("설정을 불러오지 못했습니다.  " + Safe.Error(e));
		}
		mode.setSelectedItem(options.mode);
		mode.addActionListener(e -> ChangeMode());
		jars.Criteria(options.strict);
		Subtitle();
		Refresh();
		Log("폴더를 선택하면 자동으로 분석합니다. 프로젝트 적용 시 Ant 프로젝트를 백업하고 현재 폴더를 Gradle로 전환합니다.");
	}

	private void Message(String text) {
		JOptionPane.showMessageDialog(this, text, "AmazingAnt", JOptionPane.INFORMATION_MESSAGE);
	}

	private void ChangeMode() {
		Project.Mode selected = (Project.Mode)mode.getSelectedItem();
		boolean changed = selected != options.mode;
		if (busy || !changed && options.clean == clean.isSelected()) {
			return;
		}
		options.mode = selected;
		// 정리한 사본과 일반 사본의 결과를 서로 재사용하지 않도록 미적용 프로젝트만 초기화
		options.clean = selected == Project.Mode.BUILD && clean.isSelected();
		clean.setSelected(options.clean);
		for (Project p : projects) {
			if (p.appliedPath == null) {
				p.Reset();
			}
		}
		Subtitle();
		progress.setValue(0);
		counts.setText("성공 0건   실패 0건");
		current.setText(projects.isEmpty() ? "폴더 선택 대기" : "대상을 체크하고 " + Action() + " 버튼을 누르세요.");
		if (changed) {
			Log("검증 방식 변경  " + selected);
			SaveSettings();
		} else {
			Log(options.clean ? "Clean Project  ·  기본 선택으로 검증합니다. 프로젝트 적용에서 삭제 항목을 변경하면 다시 검증합니다." : "Clean Project 해제");
		}
		Refresh();
	}

	private String Action() {
		return options.mode == Project.Mode.SKIP ? "변환 준비" : "변환 및 검증";
	}

	private void Count() {
		long selected = projects.stream().filter(p -> p.checked).count();
		total.setText("선택 " + selected + " / 전체 " + projects.size());
		all.setSelected(selected > 0 && selected == projects.size());
		all.setEnabled(!busy && !projects.isEmpty());
		report.setEnabled(!busy && !projects.isEmpty());
		long ready = projects.stream().filter(this::Eligible).count();
		long risky = projects.stream().filter(this::ForceSelected).count();
		verify.setEnabled(!busy && projects.stream().anyMatch(p -> p.checked && p.appliedPath == null));
		apply.setEnabled(!busy && ready > 0);
		force.setVisible(risky > 0);
		force.setEnabled(!busy && risky > 0);
		force.setToolTipText("체크한 강제 전환 대상 " + risky + "개의 사유와 백업 경로를 확인합니다.");
		boolean skip = options.mode == Project.Mode.SKIP;
		clean.setEnabled(!busy && !skip);
		clean.setToolTipText(skip ? "Ant와 Gradle 빌드 후 비교를 선택해야 사용할 수 있습니다."
				: "기본 선택으로 빌드해 비교합니다. 프로젝트 적용에서 삭제할 파일과 폴더를 바꿀 수 있습니다.");
		apply.setToolTipText(ready > 0 ? ready + "개 프로젝트를 백업하고 " + (skip ? "검증 없이 " : "") + "Gradle로 전환합니다."
				: Action() + " 버튼을 먼저 누르세요.");
		verify.setText(Action());
		verify.setToolTipText(skip ? "원본은 ‘프로젝트 적용’ 단계에서 변경합니다."
				: options.clean ? "정리한 사본의 Gradle JAR을 Ant JAR과 비교합니다." : "임시 폴더에서 빌드한 두 JAR을 비교합니다.");
		modeHint.setText(options.clean ? "프로젝트 적용에서 삭제할 파일과 폴더를 선택합니다."
				: risky > 0 ? "일반 적용 " + ready + "개  ·  강제 전환 대상 " + risky + "개" : verify.getToolTipText());
		Highlight(folder, projects.isEmpty());
		Highlight(verify, selected > 0 && ready == 0);
		Highlight(apply, ready > 0);
	}

	private boolean Eligible(Project p) {
		return p.checked && p.Ready() && p.skipped == (options.mode == Project.Mode.SKIP)
				&& options.clean == (p.clean != null) && p.appliedPath == null;
	}

	private boolean ForceSelected(Project p) {
		return !options.clean && p.checked && p.appliedPath == null && p.Forceable();
	}

	// 검색이나 상태 필터로 표시되지 않는 프로젝트도 전체 선택 및 해제 대상에 포함
	private void Select(boolean value) {
		for (Project p : projects) {
			p.checked = value;
		}
		Refresh();
	}

	private void Refresh() {
		model.fireTableDataChanged();
		Count();
	}

	private void Filter() {
		String query = search.getText().toLowerCase(Locale.ROOT);
		int status = filter.getSelectedIndex();
		sorter.setRowFilter(new RowFilter<Model, Integer>() {
			public boolean include(Entry<? extends Model, ? extends Integer> entry) {
				Project p = projects.get(entry.getIdentifier());
				if (!(p.name + " " + p.root).toLowerCase(Locale.ROOT).contains(query)) {
					return false;
				}
				switch (status) {
					case 0: return true;
					case 1: return !NeedsReview(p);
					case 2: return !p.Analyzed();
					case 3: return !p.conflicts.isEmpty();
					case 4: return p.verified;
					case 5: return !p.skipped && !p.verified && !p.reason.isEmpty();
					case 6: return p.skipped;
					case 7: return p.applied.equals("적용 완료");
					case 8: return p.applied.contains("보류");
					default:
						if (Comparison.ENCODING.equals(FILTERS[status])) {
							return p.result != null && !p.result.encodings.isEmpty();
						}
						if ("IDE JAR 추가".equals(FILTERS[status])) {
							return p.eclipse.NeedsApproval() || !p.factory.jars.isEmpty();
						}
						if ("확인 권장".equals(FILTERS[status])) {
							return p.Analyzed() && !p.warnings.isEmpty();
						}
						if ("강제 전환 대상".equals(FILTERS[status])) {
							return p.Forceable();
						}
						if ("강제 전환 완료".equals(FILTERS[status])) {
							return p.forced;
						}
						return status == FILTERS.length - 1 ? !p.charset.errors.isEmpty() || !p.charset.changes.isEmpty()
							: p.Status().contains(FILTERS[status]);
				}
			}
		});
	}

	private Project Row() {
		if (table.getSelectedRow() < 0) {
			Message("목록에서 프로젝트 행을 먼저 선택하세요.");
			return null;
		}
		return projects.get(table.convertRowIndexToModel(table.getSelectedRow()));
	}

	private void Log(String line) {
		log.append(Safe.Redact(line) + "\n");
		try {
			if (log.getDocument().getLength() > 150000) {
				log.getDocument().remove(0, 50000);
			}
		} catch (BadLocationException ignored) {
		}
		log.setCaretPosition(log.getDocument().getLength());
	}

	interface Job {
		void Run(Consumer<String> output) throws Exception;
	}

	void Start(String title, Job job, Runnable completed) {
		if (busy) {
			return;
		}
		busy = true;
		stopping = false;
		success = failure = 0;
		controls.forEach(c -> c.setEnabled(false));
		cancel.setEnabled(true);
		cancel.setVisible(true);
		current.setText(title);
		counts.setText("성공 0건   실패 0건");
		progress.setValue(0);
		progress.setIndeterminate(true);
		Log(title);
		new SwingWorker<Void, String>() {
			protected Void doInBackground() throws Exception {
				running = Thread.currentThread();
				try {
					if (stopping) {
						throw new CancellationException();
					}
					job.Run(line -> publish(line));
					return null;
				} finally {
					running = null;
					Thread.interrupted();
				}
			}
			protected void process(List<String> lines) {
				for (String line : lines) {
					Log(line);
				}
			}
			protected void done() {
				progress.setIndeterminate(false);
				try {
					get();
					if (!stopping) {
						progress.setValue(100);
						current.setText(title + " 완료");
						completed.run();
					}
				} catch (Exception e) {
					Throwable cause = e.getCause() == null ? e : e.getCause();
					if (!stopping) {
						current.setText(title + " 실패");
						Log("오류  " + Safe.Redact(cause.getMessage()));
					}
				} finally {
					if (stopping) {
						current.setText("작업 취소됨");
					}
					Log(current.getText());
					busy = false;
					cancel.setEnabled(false);
					cancel.setVisible(false);
					controls.forEach(c -> c.setEnabled(true));
					Refresh();
				}
			}
		}.execute();
	}

	private void Cancel() {
		// 빌드 프로세스 종료와 임시 파일 정리가 끝난 후 done()에서 버튼 활성화
		stopping = true;
		current.setText("취소 및 임시 파일 정리 중…");
		cancel.setEnabled(false);
		Thread thread = running;
		if (thread != null) {
			thread.interrupt();
		}
	}

	private void Step(String label, int index, int size, boolean ok) {
		Step(label, index, size, ok, false);
	}

	private void Step(String label, int index, int size, boolean ok, boolean forced) {
		SwingUtilities.invokeLater(() -> {
			if (ok) {
				success++;
			} else {
				failure++;
			}
			counts.setText((forced ? "강제 전환 " : "성공 ") + success + "건   실패 " + failure + "건");
			progress.setIndeterminate(false);
			progress.setValue(100 * index / size);
			current.setText(label + "  " + index + " / " + size);
			Refresh();
		});
	}

	private void Analyze() {
		projects.clear();
		search.setText("");
		filter.setSelectedIndex(0);
		Refresh();
		Path base = Paths.get(root.getText());
		List<Project> found = new ArrayList<>();
		Start("프로젝트 분석", output -> {
			found.addAll(Workflow.Analyze(base, options.target, options.encodings, output, this::Step));
		}, () -> {
			projects.addAll(found);
			long count = projects.stream().filter(Project::Analyzed).count();
			long warnings = projects.stream().filter(p -> p.Analyzed() && !p.warnings.isEmpty()).count();
			counts.setText("분석 완료 " + (count - warnings) + "건" + (warnings == 0 ? "" : "   확인 권장 " + warnings + "건")
					+ "   수정 필요 " + (projects.size() - count) + "건");
			if (found.isEmpty()) {
				current.setText("build.xml을 찾지 못했습니다.");
			} else {
				current.setText(count < projects.size() || warnings > 0 ? "분석 상태에서 수정 필요 또는 확인 권장을 눌러 조치 방법을 확인하세요."
						: "대상을 체크하고 " + Action() + " 버튼을 누르세요.");
				Log("프로젝트를 더블클릭하면 분석 결과와 빌드 로그를 볼 수 있습니다.");
			}
		});
	}

	private JScrollPane Preview(String text) {
		JTextArea area = new JTextArea(text);
		area.setLineWrap(true);
		JScrollPane pane = Text(area);
		Dimension screen = getToolkit().getScreenSize();
		int height = Math.max(156, Math.min(340, text.split("\n").length * 19 + 42));
		pane.setPreferredSize(new Dimension(Math.min(660, screen.width - 210), Math.min(height, screen.height - 240)));
		return pane;
	}

	private void Encoding() {
		Project p = Row();
		if (p == null) {
			return;
		}
		if (p.appliedPath != null || !p.review.isEmpty()) {
			Detail();
			return;
		}
		JComboBox<String> field = new JComboBox<>(new String[]{"Ant 설정 사용", "UTF-8", "MS949 (CP949)", "EUC-KR"});
		field.setSelectedIndex(SourceEncoding.CHOICES.indexOf(p.charset.selected) + 1);
		field.getAccessibleContext().setAccessibleName("컴파일 인코딩");
		Object[] content = {Group(new JLabel("컴파일 인코딩  "), field),
				"Ant 설정  " + (p.encoding.isEmpty() ? "미지정 (기본 UTF-8)" : p.encoding),
				"설정을 바꾸면 해당 프로젝트만 다시 검사합니다. 소스는 프로젝트 적용 시 백업 후 변환합니다.",
				Preview(Safe.Redact(p.charset.Summary()))};
		if (JOptionPane.showConfirmDialog(this, content, p.name + " 소스 인코딩", JOptionPane.OK_CANCEL_OPTION,
				JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
			return;
		}
		int index = field.getSelectedIndex();
		String selected = index == 0 ? "" : SourceEncoding.CHOICES.get(index - 1);
		if (p.charset.selected.equals(selected)) {
			return;
		}
		p.Reset();
		// 소스 인코딩에 따라 JUnit 참조도 달라질 수 있으므로 해당 프로젝트의 의존성까지 다시 확인
		String key = SourceEncoding.Key(p.root);
		Map<String, String> encodings = new HashMap<>(options.encodings);
		if (selected.isEmpty()) {
			encodings.remove(key);
		} else {
			encodings.put(key, selected);
		}
		List<Project> updated = new ArrayList<>(projects);
		int row = projects.indexOf(p);
		Start("소스 인코딩 검사", output -> {
			Project result = AntAnalyzer.Analyze(p.root, options.target, encodings);
			if (!p.fingerprint.equals(result.fingerprint)) {
				throw new IOException("분석 후 원본 변경. 재분석 필요");
			}
			result.checked = p.checked;
			updated.set(row, result);
			Libraries.Conflicts(updated);
		}, () -> {
			Project result = updated.get(row);
			projects.set(row, result);
			options.encodings.clear();
			options.encodings.putAll(encodings);
			SaveSettings();
			current.setText(result.name + "  " + result.charset.Status());
		});
	}

	// 승인 후 검증은 사본에서 진행하고 실제 소스는 프로젝트 적용 시에만 변경
	private boolean ApproveEncoding(Project p) {
		return Approve(p, "인코딩 변환 확인", "인코딩 변환 허용", () -> new Object[]{
				"컴파일 인코딩과 다른 Java 파일이 있습니다. 추정한 인코딩과 경로를 확인하세요.",
				"프로젝트 적용 시 원본을 _ant에 백업하고 현재 폴더의 아래 소스 파일을 변환합니다.",
				options.mode == Project.Mode.SKIP || p.skipAnt ? "검증 안 함  ·  지금은 소스를 변경하지 않습니다." : "검증 단계에서는 임시 사본만 변경합니다.",
				Preview(Safe.Redact(p.charset.Summary()))});
	}

	private static String LibrarySettings(Project p) {
		StringJoiner text = new StringJoiner("\n\n");
		for (String summary : Arrays.asList(p.eclipse.Summary(), p.junit.Summary(), p.ide.Summary(), p.dependencies.Summary())) {
			if (!summary.isEmpty()) {
				text.add(summary);
			}
		}
		return Safe.Redact(text.toString());
	}

	private boolean ApproveLibraries(Project p) {
		return Approve(p, "IDE JAR 사용 확인", "JAR 사용 허용", () -> new Object[]{
				"IDE 설정에서 찾은 JAR과 참조하는 라이브러리를 빌드에 반영합니다. 출처와 경로를 확인하세요.",
				options.mode == Project.Mode.SKIP || p.skipAnt ? "검증 안 함  ·  빌드와 JAR 비교를 생략합니다."
						: "검증 단계에서는 임시 사본의 Ant와 Gradle 빌드에만 반영합니다.",
				"프로젝트 적용 시 원본을 백업하고 외부 JAR만 현재 폴더의 lib에 복사합니다.",
				Preview(LibrarySettings(p))});
	}

	// 컴파일 중에 코드가 실행되므로 일반 클래스패스와 별도로 승인
	private boolean ApproveFactory(Project p) {
		String name = p.factory.implicit ? "컴파일러 확장" : "프로세서";
		return Approve(p, name + " 실행 확인", name + " 실행 허용", () -> new Object[]{
				p.factory.implicit ? "클래스패스에서 찾은 컴파일러 확장이 컴파일할 때 JAR 안의 코드를 실행할 수 있습니다."
						: ".factorypath의 어노테이션 프로세서는 컴파일할 때 JAR 안의 코드를 실행합니다.",
				options.mode == Project.Mode.SKIP || p.skipAnt ? "검증 안 함  ·  지금은 실행하지 않으며 프로젝트 적용 후 Gradle 빌드 시 실행될 수 있습니다."
						: "검증 시 임시 사본의 Ant와 Gradle 빌드에서, 프로젝트 적용 후에도 Gradle 빌드에서 실행될 수 있습니다.",
				"출처와 경로를 확인하고 신뢰하는 JAR만 허용하세요. 외부 JAR은 적용 시 lib에 복사합니다.",
				Preview(Safe.Redact(p.factory.Summary() + "\n" + p.dependencies.Summary() + (p.warnings.isEmpty() ? "" : "\n\n" + p.Warning())))});
	}

	// 확인 창만 화면 스레드에서 표시하고 프로젝트마다 승인을 다시 받음
	private boolean Approve(Project p, String title, String allow, Supplier<Object[]> content) {
		FutureTask<Boolean> choice = new FutureTask<>(() -> {
			if (stopping) {
				return false;
			}
			current.setText(title + "  " + p.name);
			String[] buttons = {allow, "건너뛰기"};
			return JOptionPane.showOptionDialog(this, content.get(), p.name + " " + title, JOptionPane.DEFAULT_OPTION,
					JOptionPane.QUESTION_MESSAGE, null, buttons, buttons[1]) == 0;
		});
		SwingUtilities.invokeLater(choice);
		try {
			return choice.get();
		} catch (InterruptedException e) {
			choice.cancel(false);
			Thread.currentThread().interrupt();
			throw new CancellationException();
		} catch (ExecutionException e) {
			throw new IllegalStateException(e.getCause());
		}
	}

	// 엄격 검증 변경 시 미적용 프로젝트의 기존 비교 결과로 다시 판정
	private void Reevaluate() {
		boolean exact = options.strict;
		int passed = 0, failed = 0;
		for (Project p : projects) {
			if (p.skipped || p.appliedPath != null || p.result == null && p.reason.isEmpty()) {
				continue;
			}
			if (p.Evaluate(exact)) {
				passed++;
			} else {
				failed++;
			}
		}
		if (passed + failed > 0) {
			String label = exact ? "엄격 검증" : "일반 검증";
			current.setText(label + " 기준으로 미적용 프로젝트 재판정");
			counts.setText("성공 " + passed + "건   실패 " + failed + "건");
			Log(current.getText() + "  " + counts.getText());
			Refresh();
		}
	}

	private void Verify() {
		List<Project> list = new ArrayList<>();
		projects.stream().filter(p -> p.checked && p.appliedPath == null).forEach(list::add);
		Start(Action(), output -> {
			try (Builds builds = new Builds(options, output)) {
				int i = 0;
				for (Project p : list) {
					Safe.Check();
					SwingUtilities.invokeLater(() -> current.setText(Action() + " 중  " + p.name));
					builds.Verify(p, this::ApproveEncoding, this::ApproveLibraries, this::ApproveFactory);
					output.accept(p.name + "  " + p.Status() + "  " + p.reason);
					Step(p.name, ++i, list.size(), p.Ready());
				}
			}
		}, () -> {
			long ready = projects.stream().filter(this::Eligible).count();
			long risky = projects.stream().filter(this::ForceSelected).count();
			if (options.mode == Project.Mode.SKIP) {
				counts.setText("변환 준비 " + ready + "건   보류 " + (list.size() - ready) + "건");
			}
			if (risky > 0) {
				current.setText("강제 전환 대상 " + risky + "개  ·  더블클릭해 사유를 먼저 확인하세요.");
			} else if (ready > 0) {
				current.setText(options.mode == Project.Mode.SKIP ? ready + "개 프로젝트 변환 준비 완료  ·  프로젝트 적용 버튼을 누르세요."
						: "검증 완료  ·  " + ready + "개 프로젝트를 적용할 수 있습니다.");
			} else if (list.stream().anyMatch(p -> p.reason.startsWith("엄격"))) {
				current.setText("엄격 검증 실패  ·  설정에서 검증 기준을 확인하세요.");
			} else if (failure > 0) {
				current.setText("프로젝트를 더블클릭해 실패 사유를 확인하세요.");
			}
		});
	}

	// 성공한 프로젝트 적용과 검증되지 않은 프로젝트의 강제 전환은 각각 별도로 확인
	private void ApplySelected(boolean forced) {
		List<Project> list = new ArrayList<>();
		boolean exact = options.strict;
		for (Project p : projects) {
			if (forced ? ForceSelected(p) : Eligible(p) && (p.skipped || p.Evaluate(exact))) {
				list.add(p);
			}
		}
		if (list.isEmpty()) {
			Refresh();
			return;
		}
		ApplyDialog dialog = new ApplyDialog(this, list, forced);
		if (!dialog.Confirm()) {
			return;
		}
		boolean skipConfirmed = options.mode == Project.Mode.SKIP;
		boolean cleanConfirmed = dialog.CleanConfirmed();
		Map<Project, Set<String>> selections = dialog.Selections();
		Start(forced ? "강제 전환" : "프로젝트 적용", output -> {
			try (Builds builds = new Builds(options, output)) {
				int i = 0;
				for (Project p : list) {
					Safe.Check();
					if (cleanConfirmed) {
						Set<String> selected = selections.get(p);
						if (!p.clean.selected.equals(selected)) {
							SwingUtilities.invokeLater(() -> current.setText("삭제 선택 변경 후 재검증 중  " + p.name));
						}
						if (!builds.Reverify(p, selected)) {
							p.applied = "적용 보류 (삭제 선택 재검증 실패)";
							output.accept(p.name + "  " + p.applied + "  " + p.reason);
							Step(p.name, ++i, list.size(), false);
							continue;
						}
					}
					Safe.Check();
					SwingUtilities.invokeLater(() -> current.setText("Ant 백업 및 Gradle 전환 중  " + p.name));
					if (forced) {
						Apply.Force(p);
					} else {
						Apply.Run(p, skipConfirmed, exact, cleanConfirmed);
					}
					output.accept(p.name + "  " + p.ApplyDetail());
					Step(p.name, ++i, list.size(), p.appliedPath != null && p.forced == forced, forced);
				}
			}
		}, () -> {
			if (cleanConfirmed && failure > 0) {
				current.setText("적용 완료 " + success + "개  ·  적용 보류 " + failure + "개  ·  프로젝트 상세와 로그를 확인하세요.");
			}
		});
	}

	private void Save() {
		JFileChooser chooser = new JFileChooser();
		chooser.setDialogTitle("결과 보고서 저장 (새 파일)");
		FileNameExtensionFilter csv = new FileNameExtensionFilter("CSV (Excel)", "csv");
		chooser.setAcceptAllFileFilterUsed(false);
		chooser.addChoosableFileFilter(csv);
		chooser.addChoosableFileFilter(new FileNameExtensionFilter("JSON", "json"));
		chooser.setFileFilter(csv);
		chooser.setSelectedFile(new File("AmazingAnt"));
		if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
			String file = chooser.getSelectedFile().toString();
			Path path = Paths.get(file.matches("(?i).*\\.(json|csv)") ? file : file + (chooser.getFileFilter() == csv ? ".csv" : ".json"));
			Start("보고서 저장", output -> Report.Save(path, projects), () -> Log(path.toString()));
		}
	}

	private static JScrollPane Text(String value) {
		return Text(new JTextArea(Safe.Redact(value), 25, 82));
	}

	private static JScrollPane Text(JTextArea area) {
		area.setMargin(new Insets(10, 10, 10, 10));
		area.setEditable(false);
		area.setCaretPosition(0);
		return new JScrollPane(area);
	}

	private void Compare() {
		boolean show = !jars.isVisible();
		if (!show) {
			jars.Cancel();
		}
		cards.show(pages, show ? "jars" : "projects");
		compare.setText(show ? "프로젝트로 돌아가기" : "JAR 비교");
		compare.setToolTipText(show ? "프로젝트 목록으로 돌아갑니다." : "프로젝트 없이 두 JAR을 비교하는 화면을 엽니다.");
		Subtitle();
		validate();
		if (show) {
			jars.left.requestFocusInWindow();
		}
	}

	private void Subtitle() {
		String criteria = options.strict ? "엄격 검증 (SHA-256)" : "일반 검증";
		subtitle.setText(jars.isVisible() ? "JAR 비교  ·  " + criteria : options.mode == Project.Mode.SKIP ? "검증 안 함" : criteria);
	}

	private void Detail() {
		Project p = Row();
		if (p == null) {
			return;
		}
		JTabbedPane tabs = new JTabbedPane();
		if (NeedsReview(p) || !p.reason.isEmpty() || p.forced) {
			tabs.addTab("검토 내용", new ReviewPanel(p));
		}
		tabs.addTab("Ant 분석", Text(p.Summary() + "\n\n" + p.ApplyDetail()));
		tabs.addTab("소스 인코딩", Text(p.charset.Summary() + (p.result == null || p.result.encodings.isEmpty()
				? "" : "\n\nJAR 소스 인코딩 차이\n" + String.join("\n", p.result.encodings))));
		StringJoiner libs = new StringJoiner("\n\n");
		String libraries = LibrarySettings(p);
		if (!libraries.isEmpty()) {
			libs.add(libraries);
		}
		if (!p.conflicts.isEmpty()) {
			libs.add(Safe.Redact(String.join("\n", p.conflicts)));
		}
		p.libraries.forEach(l -> libs.add(Safe.Redact(l.toString())));
		tabs.addTab("라이브러리", Text(new JTextArea(libs.toString(), 25, 82)));
		String factory = p.factory.Summary(), launch = p.launch.Summary();
		StringJoiner eclipseSettings = new StringJoiner("\n\n");
		if (p.junit.present) {
			eclipseSettings.add(p.junit.Summary());
		}
		if (!factory.isEmpty()) {
			eclipseSettings.add(factory);
			if (!p.factory.jars.isEmpty()) {
				eclipseSettings.add((p.factory.implicit ? "컴파일러 확장 실행  " : "컴파일 시 프로세서 실행  ")
						+ (p.factoryApproved ? "승인" : "미승인"));
			}
		}
		if (!launch.isEmpty()) {
			eclipseSettings.add(launch).add("검증 시에는 실행하지 않습니다. 적용 후 gradle --offline <작업명>으로 직접 실행하세요.");
		}
		if (eclipseSettings.length() > 0) {
			tabs.addTab("Eclipse 설정", Text(eclipseSettings.toString()));
		}
		tabs.addTab("build.gradle", Text(p.script + "\n// settings.gradle\n" + p.settings));
		tabs.addTab("Ant 로그", Text(p.ant + "\n" + p.antLog));
		tabs.addTab("Gradle 로그", Text(p.gradleLog));
		tabs.addTab("JAR 비교", Text(p.reason + "\n" + (p.result == null ? p.Status() : p.result.Summary())));
		tabs.addTab("불일치 파일", Text(p.result == null ? p.Status() : String.join("\n", p.result.differences)));
		Dimension screen = getToolkit().getScreenSize();
		Dimension size = tabs.getPreferredSize();
		tabs.setPreferredSize(new Dimension(Math.min(size.width, screen.width - 120), Math.min(size.height, screen.height - 180)));
		JOptionPane.showMessageDialog(this, tabs, p.name + " 상세", JOptionPane.PLAIN_MESSAGE);
	}

	private void SaveSettings() {
		String projectFolder = root.getText().isEmpty() ? saved.ProjectFolder() : root.getText();
		try {
			saved.Save(options, projectFolder);
		} catch (IOException | RuntimeException e) {
			String warning = "현재 화면에 적용했지만 설정을 저장하지 못했습니다.  " + Safe.Error(e);
			Log(warning);
			Message(warning);
		}
	}

	private void Settings() {
		SettingsPanel panel = new SettingsPanel(options);
		if (JOptionPane.showConfirmDialog(this, panel, "설정", JOptionPane.OK_CANCEL_OPTION,
				JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
			return;
		}
		boolean targetChanged = !options.target.equals(panel.target.getText().trim());
		boolean strictChanged = options.strict != panel.strict.isSelected();
		options.jdk = panel.jdk.getText().trim();
		if (!BundledTools.INCLUDED) {
			options.ant = panel.ant.getText().trim();
			options.gradle = panel.gradle.getText().trim();
		}
		options.timeout = (Integer)panel.timeout.getValue();
		options.target = panel.target.getText().trim();
		options.strict = panel.strict.isSelected();
		Subtitle();
		jars.Criteria(options.strict);
		SaveSettings();
		if (targetChanged && !root.getText().isEmpty()) {
			Log("Ant Target이 변경되어 프로젝트를 다시 분석합니다.");
			Analyze();
			return;
		}
		if (strictChanged) {
			Reevaluate();
		}
	}
}
