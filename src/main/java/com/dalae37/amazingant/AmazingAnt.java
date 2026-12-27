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
			"결과물 비교", "적용 상태", "기존 Ant JAR"};
	private static final String[] FILTERS = {"전체 상태", "분석 완료", "수동 검토", "충돌 있음", "검증 성공", "검증 실패",
			"기존 JAR 사용", "적용 완료", "적용 보류", "바이너리 동일", "내부 콘텐츠 동일", "클래스 불일치",
			"리소스 불일치", "Manifest 불일치", "라이브러리 불일치", "검증 불가"};

	final Project.Options options = new Project.Options();
	private final UserSettings saved;
	private final CardLayout cards = new CardLayout();
	private final JPanel pages = new JPanel(cards);
	final JarComparisonPanel jars = new JarComparisonPanel();
	private final JPopupMenu rowMenu = new JPopupMenu();
	final JMenuItem assignJar, disconnectJar;
	final JTextField root = new JTextField(), search = new JTextField();
	final JCheckBox all = new JCheckBox("전체 선택");
	private Path referenceDirectory;
	final JComboBox<Project.Mode> mode = new JComboBox<>(Project.Mode.values());
	final JTextField referencePath = new JTextField();
	final JLabel connections = Label("", 13, MUTED, false);
	private final JPanel modeDetails = new JPanel(new CardLayout());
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
	private final TableColumn reference = table.getColumnModel().getColumn(8);
	private final JLabel total = Label("", 13, MUTED, false);
	private final JLabel subtitle = Label("", 13, new Color(0xCCDED6), false);
	final JButton folder = Button("폴더 선택", this::ChooseProject);
	final JButton referenceFolder = Button("기존 JAR 폴더 선택", this::ChooseReferences);
	final JButton clearReference = Button("연결 해제", () -> MapDirectory(null, false));
	final JButton verify = Button("변환 및 검증", this::Verify);
	final JButton apply = Button("프로젝트 적용", this::ApplySelected);
	private final JButton report = Button("보고서 저장", this::Save);
	final JButton compare = Button("두 JAR 비교", this::Compare);
	final JButton settings = Button("설정", this::Settings);
	private volatile Thread running;
	private volatile boolean stopping;
	boolean busy;
	private boolean skipReferences;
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
				case 2: return p.Analysis();
				case 3: return p.libraries.size();
				case 4: return p.ant;
				case 5: return p.gradle;
				case 6: return p.Status() + (p.reason.startsWith("엄격") ? " (엄격 실패)" : "");
				case 7: return p.applied;
				default:
					if (p.reference != null) {
						return p.mapping + " · " + p.reference.getFileName();
					}
					return p.jar.isEmpty() ? p.mapping : p.mapping + " · " + Paths.get(p.jar).getFileName();
			}
		}
		public void setValueAt(Object value, int row, int col) {
			projects.get(row).checked = Boolean.TRUE.equals(value);
			fireTableCellUpdated(row, col);
			Count();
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
		modeSize.width = Math.max(modeSize.width, mode.getFontMetrics(mode.getFont()).stringWidth(Project.Mode.EXISTING.toString()) + 52);
		mode.setPreferredSize(modeSize);
		mode.getAccessibleContext().setAccessibleName("검증 방식");
		verification.add(Group(modeLabel, mode), BorderLayout.WEST);
		modeDetails.setOpaque(false);
		modeDetails.add(Label("Ant 빌드에 실패하면 기존 JAR을 선택할 수 있습니다.", 13, MUTED, false), Project.Mode.BUILD.name());
		JPanel existing = Bar(Color.WHITE, 0, 0);
		PathField(referencePath, this::ChooseReferences);
		referencePath.getAccessibleContext().setAccessibleName("기존 JAR 폴더");
		referenceFolder.setToolTipText("하위 폴더에서 프로젝트별 JAR 파일명을 찾아 자동 연결합니다.");
		clearReference.setToolTipText("폴더와 직접 지정한 기존 JAR 연결을 해제합니다.");
		existing.add(referencePath);
		existing.add(Group(referenceFolder, clearReference), BorderLayout.EAST);
		modeDetails.add(existing, Project.Mode.EXISTING.name());
		verification.add(modeDetails);
		verification.add(Group(verify, apply), BorderLayout.EAST);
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
		connections.setBorder(new EmptyBorder(0, 0, 0, 6));
		all.setToolTipText("필터로 가려진 프로젝트를 포함해 전체 선택 또는 해제");
		all.addActionListener(e -> Select(all.isSelected()));
		connections.setToolTipText("프로젝트를 우클릭하면 기존 JAR을 직접 지정할 수 있습니다.");
		bar.add(Group(Label("프로젝트 목록", 15, INK, true), all, total, connections), BorderLayout.WEST);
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
		if (!previous.isEmpty() && !path.toString().equals(previous) && referenceDirectory != null) {
			referenceDirectory = null;
			Log("프로젝트 폴더가 변경되어 이전 JAR 폴더 연결을 해제했습니다.");
		}
		root.setText(path.toString());
		if (!previous.equals(root.getText()) && (referenceDirectory != null || !saved.ProjectFolder().isEmpty())) {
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
		int[] widths = {48, 166, 105, 90, 135, 102, 181, 150, 225};
		for (int i = 0; i < widths.length; i++) {
			TableColumn column = table.getColumnModel().getColumn(i);
			column.setPreferredWidth(widths[i]);
			column.setMinWidth(i == 0 ? 46 : Math.min(86, widths[i]));
			if (i == 0) {
				column.setMaxWidth(54);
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
				String detail = p.root + "  " + value + "  " + p.reason + "  " + String.join(", ", p.review);
				if (column == 7) {
					detail = p.ApplyDetail();
				} else if (column == 8) {
					detail = p.reference == null ? value + "  ·  우클릭하여 기존 JAR 지정" : p.reference.toString();
				}
				setToolTipText(Safe.Redact(detail));
				if (!selected) {
					setBackground(Color.WHITE);
					String text = value.toString();
					setForeground(text.matches(".*(실패|불일치|보류|수동 검토|검증 불가).*") ? new Color(174, 60, 35)
							: text.matches(".*(동일|성공|적용 완료).*") ? ACCENT : INK);
				}
				return this;
			}
		});
		table.addMouseListener(new MouseAdapter() {
			public void mouseClicked(MouseEvent e) {
				if (!busy && SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 2 && table.rowAtPoint(e.getPoint()) >= 0 && table.columnAtPoint(e.getPoint()) > 0) {
					Detail();
				}
			}
		});
		Menu("상세 보기", this::Detail);
		assignJar = Menu("기존 JAR 지정…", this::Reference);
		disconnectJar = Menu("기존 JAR 연결 해제", () -> {
			Project p = Row();
			if (p != null && p.appliedPath == null && p.reference != null) {
				SetReference(p, null);
			}
		});
		table.addMouseListener(new MouseAdapter() {
			private void Popup(MouseEvent e) {
				int row = table.rowAtPoint(e.getPoint());
				if (e.isPopupTrigger() && !busy && row >= 0) {
					table.setRowSelectionInterval(row, row);
					Project p = projects.get(table.convertRowIndexToModel(row));
					assignJar.setEnabled(p.appliedPath == null);
					disconnectJar.setEnabled(p.appliedPath == null && p.reference != null);
					rowMenu.show(table, e.getX(), e.getY());
				}
			}
			public void mousePressed(MouseEvent e) { Popup(e); }
			public void mouseReleased(MouseEvent e) { Popup(e); }
		});
		table.registerKeyboardAction(e -> {
			if (!busy && table.getSelectedRow() >= 0) {
				Detail();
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
		controls.addAll(Arrays.asList(table, search, filter, all, root, mode, referencePath));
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
			referenceDirectory = saved.Reference();
			if (referenceDirectory != null && !Files.isDirectory(referenceDirectory)) {
				referenceDirectory = null;
				Log("저장한 기존 JAR 폴더를 찾지 못했습니다. 기존 JAR 폴더를 다시 선택하세요.");
			}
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

	private boolean Confirm(String text) {
		Object content = text.split("\\n").length > 12 || text.length() > 600 ? Text(text) : text;
		return JOptionPane.showConfirmDialog(this, content, "적용 확인", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION;
	}

	private Path Choose(String title) {
		JFileChooser picker = new JFileChooser();
		picker.setDialogTitle(title);
		picker.setFileFilter(new FileNameExtensionFilter("JAR 파일", "jar"));
		return picker.showOpenDialog(this) == JFileChooser.APPROVE_OPTION ? picker.getSelectedFile().toPath() : null;
	}

	private void Columns() {
		boolean show = options.mode == Project.Mode.EXISTING
				|| projects.stream().anyMatch(p -> p.reference != null);
		boolean visible = table.convertColumnIndexToView(reference.getModelIndex()) >= 0;
		if (show && !visible) {
			table.addColumn(reference);
		} else if (!show && visible) {
			table.removeColumn(reference);
		}
	}

	private void Connections() {
		boolean existing = options.mode == Project.Mode.EXISTING;
		((CardLayout)modeDetails.getLayout()).show(modeDetails, options.mode.name());
		int linked = (int)projects.stream().filter(p -> p.reference != null).count();
		int missing = projects.size() - linked;
		connections.setVisible(existing && !projects.isEmpty());
		connections.setText("JAR 연결 " + linked + "건   미연결 " + missing + "건");
		connections.setForeground(missing == 0 ? ACCENT : new Color(174, 60, 35));
		boolean hasDirectory = referenceDirectory != null;
		String path = hasDirectory ? referenceDirectory.toString() : "";
		if (!referencePath.getText().equals(path)) {
			referencePath.setText(path);
			referencePath.setCaretPosition(path.length());
		}
		referencePath.setToolTipText(hasDirectory ? path : "클릭하여 기존 Ant JAR이 있는 폴더를 선택하세요.");
		clearReference.setEnabled(!busy && (hasDirectory || linked > 0));
		verify.setToolTipText(existing ? "Gradle만 빌드하고 연결한 기존 Ant JAR과 비교합니다."
				: "체크한 프로젝트를 임시 폴더에서 Ant와 Gradle로 빌드하고 두 JAR을 비교합니다.");
	}

	private void ChangeMode() {
		Project.Mode selected = (Project.Mode)mode.getSelectedItem();
		if (busy || selected == options.mode) {
			return;
		}
		options.mode = selected;
		// 검증 방식을 변경한 후 이전 비교 결과로 적용하지 않도록 미적용 프로젝트만 초기화
		for (Project p : projects) {
			if (p.appliedPath == null) {
				p.Reset();
				if (selected == Project.Mode.BUILD && !"직접 지정".equals(p.mapping)) {
					Workflow.Reference(p, null, "미지정");
				}
			}
		}
		boolean existing = selected == Project.Mode.EXISTING;
		progress.setValue(0);
		counts.setText("성공 0건   실패 0건");
		current.setText(projects.isEmpty() ? "폴더 선택 대기" : existing ? "기존 JAR 폴더를 선택하거나 프로젝트를 우클릭해 JAR을 지정하세요."
				: "대상을 체크하고 변환 및 검증을 누르세요.");
		Log("검증 방식 변경  " + selected);
		SaveSettings();
		Refresh();
		if (existing && referenceDirectory != null && !projects.isEmpty()) {
			MapDirectory(referenceDirectory, true);
		}
	}

	private void Count() {
		long selected = projects.stream().filter(p -> p.checked).count();
		total.setText("선택 " + selected + " / 전체 " + projects.size());
		all.setSelected(selected > 0 && selected == projects.size());
		all.setEnabled(!busy && !projects.isEmpty());
		report.setEnabled(!busy && !projects.isEmpty());
		long ready = projects.stream().filter(this::Eligible).count();
		verify.setEnabled(!busy && projects.stream().anyMatch(p -> p.checked && p.appliedPath == null));
		apply.setEnabled(!busy && ready > 0);
		apply.setToolTipText(ready > 0 ? "검증에 성공한 " + ready + "개 프로젝트를 백업하고 현재 폴더를 Gradle로 전환합니다."
				: "검증에 성공한 미적용 프로젝트를 체크하면 활성화됩니다.");
		Highlight(folder, projects.isEmpty());
		boolean needJar = options.mode == Project.Mode.EXISTING && selected > 0
				&& projects.stream().noneMatch(p -> p.checked && p.reference != null);
		Highlight(referenceFolder, needJar);
		Highlight(verify, selected > 0 && ready == 0 && !needJar);
		Highlight(apply, ready > 0);
	}

	private boolean Eligible(Project p) {
		return p.checked && p.verified && !"적용 완료".equals(p.applied);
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
		Columns();
		Connections();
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
					case 1: return p.review.isEmpty();
					case 2: return !p.review.isEmpty();
					case 3: return !p.conflicts.isEmpty();
					case 4: return p.verified;
					case 5: return !p.verified && !p.reason.isEmpty();
					case 6: return p.existing;
					case 7: return p.applied.equals("적용 완료");
					case 8: return p.applied.contains("보류");
					default: return p.Status().contains(FILTERS[status]);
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
		SwingUtilities.invokeLater(() -> {
			if (ok) {
				success++;
			} else {
				failure++;
			}
			counts.setText("성공 " + success + "건   실패 " + failure + "건");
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
		Path dir = options.mode == Project.Mode.EXISTING ? referenceDirectory : null;
		List<Project> found = new ArrayList<>();
		Start("프로젝트 분석", output -> {
			found.addAll(Workflow.Analyze(base, options.target, dir, output, this::Step));
		}, () -> {
			projects.addAll(found);
			long count = projects.stream().filter(p -> p.review.isEmpty()).count();
			counts.setText("분석 완료 " + count + "건   수동 검토 " + (projects.size() - count) + "건");
			if (found.isEmpty()) {
				current.setText("build.xml을 찾지 못했습니다.");
			} else {
				current.setText(count > 0 ? "대상을 체크하고 변환 및 검증을 누르세요." : "프로젝트를 더블클릭해 검토 사유를 확인하세요.");
				if (options.mode == Project.Mode.EXISTING) {
					ReferenceSummary();
				}
				Log("프로젝트를 더블클릭하면 분석 결과와 빌드 로그를 볼 수 있습니다.");
			}
		});
	}

	private void ReferenceSummary() {
		Connections();
		Log(connections.getText());
		if (referenceDirectory == null && projects.stream().noneMatch(p -> p.reference != null)) {
			current.setText("기존 JAR 폴더를 선택하거나 프로젝트를 우클릭해 JAR을 지정하세요.");
		} else if (projects.stream().anyMatch(p -> p.reference == null)) {
			current.setText("미연결 프로젝트를 우클릭해 기존 JAR을 지정하세요.");
		} else {
			current.setText("기존 JAR 연결 완료  ·  대상을 체크하고 변환 및 검증을 누르세요.");
		}
	}

	private void ChooseReferences() {
		Path path = DirectoryDialog.Select(this, "기존 JAR 폴더 선택", referencePath.getText());
		if (path != null) {
			MapDirectory(path, false);
		}
	}

	private void MapDirectory(Path path, boolean keepManual) {
		if (projects.isEmpty()) {
			referenceDirectory = path;
			SaveSettings(root.getText());
			Refresh();
			current.setText("프로젝트 폴더를 선택하세요.");
			return;
		}
		// 폴더 검색을 취소하거나 실패하면 이전 경로와 프로젝트별 연결을 함께 유지
		Map<String, List<Path>> candidates = new HashMap<>();
		Start(path == null ? "기존 JAR 연결 해제" : "기존 JAR 폴더 연결", output -> candidates.putAll(Workflow.FindReferences(path)), () -> {
			Workflow.Connect(projects, path, candidates, keepManual);
			referenceDirectory = path;
			SaveSettings();
			if (path != null) {
				Log("기존 JAR 폴더  " + path);
			}
			ReferenceSummary();
			counts.setText(connections.getText());
		});
	}

	private void Reference() {
		Project p = Row();
		if (p != null) {
			Path path = Choose(p.name + " 기존 Ant JAR 지정");
			if (path != null) {
				SetReference(p, path);
			}
		}
	}

	private void SetReference(Project p, Path path) {
		Workflow.Reference(p, path, path == null ? "미지정" : "직접 지정");
		if (options.mode == Project.Mode.EXISTING) {
			ReferenceSummary();
			counts.setText(connections.getText());
		}
		Refresh();
	}

	// 선택 창은 화면 스레드에서 열고, 진행 중인 빌드는 선택한 JAR로 이어서 검증
	private Path RequestReference(Project p, boolean more) {
		FutureTask<Path> choice = new FutureTask<>(() -> {
			if (stopping || skipReferences) {
				return null;
			}
			current.setText("기존 JAR 선택 대기  " + p.name);
			String reason = p.antFailure.isEmpty() ? "기존 Ant JAR이 연결되지 않았습니다." : "Ant 빌드에 실패했습니다.";
			String message = reason + "\n" + Safe.Redact(p.name + "  ·  " + Paths.get(p.jar).getFileName())
					+ "\n기존 Ant JAR이 있으면 선택해서 검증을 계속할 수 있습니다.";
			String[] choices = more ? new String[]{"기존 JAR 선택…", "건너뛰기", "이번 작업에서 더 묻지 않기"}
					: new String[]{"기존 JAR 선택…", "건너뛰기"};
			int answer = JOptionPane.showOptionDialog(this, message, "기존 Ant JAR 선택", JOptionPane.DEFAULT_OPTION,
					JOptionPane.QUESTION_MESSAGE, null, choices, choices[0]);
			skipReferences = answer == 2;
			Path path = answer == 0 ? Choose(p.name + " 기존 Ant JAR 지정") : null;
			current.setText("검증 중  " + p.name);
			return path;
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
			if ("적용 완료".equals(p.applied) || p.result == null && p.reason.isEmpty()) {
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
		skipReferences = false;
		Start("변환 및 검증", output -> {
			try (Builds builds = new Builds(options, output)) {
				int i = 0;
				for (Project p : list) {
					Safe.Check();
					SwingUtilities.invokeLater(() -> current.setText("검증 중  " + p.name));
					boolean more = i + 1 < list.size();
					builds.Verify(p, project -> RequestReference(project, more));
					output.accept(p.name + "  " + p.Status() + "  " + p.reason);
					Step(p.name, ++i, list.size(), p.verified);
				}
			}
		}, () -> {
			long ready = projects.stream().filter(this::Eligible).count();
			if (ready > 0) {
				current.setText("검증 완료  ·  " + ready + "개 프로젝트를 적용할 수 있습니다.");
			} else if (list.stream().anyMatch(p -> p.reason.startsWith("엄격"))) {
				current.setText("엄격 검증 실패  ·  설정에서 검증 기준을 확인하세요.");
			} else if (failure > 0) {
				current.setText("프로젝트를 더블클릭해 실패 사유를 확인하세요.");
			}
		});
	}

	private void ApplySelected() {
		List<Project> list = new ArrayList<>();
		boolean exact = options.strict;
		StringJoiner refs = new StringJoiner("\n");
		for (Project p : projects) {
			if (Eligible(p) && p.Evaluate(exact)) {
				list.add(p);
				if (p.existing) {
					refs.add(p.name + "   " + p.reference);
				}
			}
		}
		if (list.isEmpty()) {
			Refresh();
			return;
		}
		ApplyDialog dialog = new ApplyDialog(this, list);
		if (!dialog.Confirm()) {
			return;
		}
		// 두 번째 확인에서 아니요를 선택하면 기존 JAR로 검증한 프로젝트만 적용 보류
		boolean confirmed = refs.length() == 0 || Confirm("기존 Ant JAR을 사용한 아래 프로젝트도 적용하시겠습니까?\n" + refs);
		Start("프로젝트 적용", output -> {
			int i = 0;
			for (Project p : list) {
				Safe.Check();
				SwingUtilities.invokeLater(() -> current.setText("Ant 백업 및 Gradle 전환 중  " + p.name));
				Apply.Run(p, confirmed, exact);
				output.accept(p.name + "  " + p.ApplyDetail());
				Step(p.name, ++i, list.size(), p.applied.equals("적용 완료"));
			}
		}, () -> {});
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
		JTextArea area = new JTextArea(Safe.Redact(value), 25, 82);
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
		compare.setText(show ? "프로젝트로 돌아가기" : "두 JAR 비교");
		compare.setToolTipText(show ? "프로젝트 목록으로 돌아갑니다." : "프로젝트 없이 두 JAR을 비교하는 화면을 엽니다.");
		Subtitle();
		validate();
		if (show) {
			jars.left.requestFocusInWindow();
		}
	}

	private void Subtitle() {
		subtitle.setText((jars.isVisible() ? "두 JAR 비교  ·  " : "") + (options.strict ? "엄격 검증 (SHA-256)" : "일반 검증"));
	}

	private void Detail() {
		Project p = Row();
		if (p == null) {
			return;
		}
		JTabbedPane tabs = new JTabbedPane();
		tabs.addTab("Ant 분석", Text(p.Summary() + "\n\n" + p.reason + "\n" + p.ApplyDetail()));
		StringJoiner libs = new StringJoiner("\n\n");
		p.libraries.forEach(l -> libs.add(l.toString()));
		tabs.addTab("라이브러리", Text(String.join("\n", p.conflicts) + "\n\n" + libs));
		tabs.addTab("build.gradle", Text(p.script + "\n// settings.gradle\n" + p.settings));
		tabs.addTab("Ant 로그", Text(p.ant + "  " + (p.reference == null ? "" : p.reference) + "\n" + p.antLog));
		tabs.addTab("Gradle 로그", Text(p.gradleLog));
		tabs.addTab("JAR 비교", Text(p.reason + "\n" + (p.result == null ? p.Status() : p.result.Summary())));
		tabs.addTab("불일치 파일", Text(p.result == null ? p.Status() : String.join("\n", p.result.differences)));
		Dimension screen = getToolkit().getScreenSize();
		Dimension size = tabs.getPreferredSize();
		tabs.setPreferredSize(new Dimension(Math.min(size.width, screen.width - 120), Math.min(size.height, screen.height - 180)));
		JOptionPane.showMessageDialog(this, tabs, p.name + " 상세", JOptionPane.PLAIN_MESSAGE);
	}

	private void SaveSettings() {
		SaveSettings(root.getText().isEmpty() ? saved.ProjectFolder() : root.getText());
	}

	private void SaveSettings(String projectFolder) {
		try {
			saved.Save(options, referenceDirectory, projectFolder);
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
