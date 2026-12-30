package com.dalae37.amazingant;

import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.tree.*;

import static com.dalae37.amazingant.Appearance.*;

final class CleanTree extends JPanel {
	private static final long serialVersionUID = 1L;
	private static final Color WARNING = new Color(174, 60, 35);
	private static final int BOX = 24;

	// 폴더 자체의 삭제 여부와 하위 항목의 선택 상태를 분리. 보호 파일이 있으면 폴더도 그대로 유지
	private static final class Node extends DefaultMutableTreeNode {
		private static final long serialVersionUID = 1L;
		final transient Project project;
		final String path;
		final transient CleanProject.Entry entry;
		int total, checked, selectable, selected, individualSelected;

		Node(Project project, String path) {
			super(project == null ? "" : path.isEmpty() ? project.name : path.substring(path.lastIndexOf('/') + 1));
			this.project = project;
			this.path = path;
			entry = path.isEmpty() ? null : project.clean.entries.get(path);
		}

		boolean CanToggle() {
			return selectable > 0 || individualSelected > 0;
		}

		Node Parent() {
			return (Node)getParent();
		}
	}

	// 검증 결과는 수정하지 않고 창을 연 시점의 선택을 별도로 관리. 대량의 경로는 백업 경로 확인과 함께 준비
	static final class Model {
		final Node root = new Node(null, "");
		final Map<Project, Set<String>> selections = new LinkedHashMap<>();
		int files, directories, changed;

		Model(List<Project> projects) {
			for (Project p : projects) {
				Node group = new Node(p, "");
				root.add(group);
				selections.put(p, new LinkedHashSet<>());
				Map<String, Node> folders = new HashMap<>();
				for (String path : p.clean.entries.keySet()) {
					Safe.Check();
					Node node = new Node(p, path);
					int split = path.lastIndexOf('/');
					(split < 0 ? group : folders.get(path.substring(0, split))).add(node);
					if (node.entry.directory) {
						folders.put(path, node);
					}
					for (Node n = node; n != null; n = n.Parent()) {
						n.total++;
						if (node.entry.selectable && (node == n || !node.entry.individual)) {
							n.selectable++;
						}
					}
					if (p.clean.selected.contains(path)) {
						Mark(node, true);
					}
				}
			}
			changed = 0;
		}

		private void Mark(Node node, boolean value) {
			Set<String> paths = selections.get(node.project);
			if (!(value ? paths.add(node.path) : paths.remove(node.path))) {
				return;
			}
			int delta = value ? 1 : -1;
			if (node.entry.directory) {
				directories += delta;
			} else {
				files += delta;
			}
			changed += node.project.clean.selected.contains(node.path) == value ? -1 : 1;
			for (Node n = node; n != null; n = n.Parent()) {
				n.checked += delta;
				if (node != n && node.entry.individual) {
					n.individualSelected += delta;
				} else if (node.entry.selectable) {
					n.selected += delta;
				}
			}
		}

		void Select(Node node, boolean reset) {
			// 상위 체크로 개별 삭제를 추가하지 않음. 개별 선택이 남아 있을 때 상위 해제로 모두 취소 가능
			boolean value = node.individualSelected == 0 && node.selected < node.selectable;
			Enumeration<?> items = node.preorderEnumeration();
			while (items.hasMoreElements()) {
				Node item = (Node)items.nextElement();
				if (item.entry != null && item.entry.selectable && (reset || !value || item == node || !item.entry.individual)) {
					Mark(item, reset ? item.entry.defaultSelected : value);
				}
			}
			// 자식 하나를 해제하면 상위 폴더도 남김. 파일을 개별 선택하더라도 빈 폴더까지 임의로 삭제하지 않음
			if (!reset && !value) {
				for (Node parent = node.Parent(); parent != null && parent.entry != null; parent = parent.Parent()) {
					if (parent.entry.selectable) {
						Mark(parent, false);
					}
				}
			}
		}
	}

	final JTree tree = new JTree(new DefaultMutableTreeNode());
	final JButton reset = new JButton("기본값 복원");
	private final JLabel count = new TreeLabel(13, INK);
	private final JLabel notice = new TreeLabel(13, MUTED);
	private final transient Runnable onChange;
	private transient Model model;

	CleanTree(Runnable onChange) {
		super(new BorderLayout(0, 6));
		this.onChange = onChange;
		setOpaque(false);
		count.setFont(ScreenFont.BOLD);
		count.setText("삭제 목록 확인 중…");
		Style(reset, Color.WHITE);
		reset.setEnabled(false);
		reset.addActionListener(e -> {
			model.Select(model.root, true);
			Update();
		});
		add(Group(count, Box.createHorizontalGlue(), notice, reset), BorderLayout.NORTH);
		tree.setRootVisible(false);
		tree.setShowsRootHandles(true);
		tree.setRowHeight(26);
		tree.setLargeModel(true);
		tree.setVisibleRowCount(12);
		tree.setCellRenderer(new Row());
		tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
		tree.getAccessibleContext().setAccessibleName("삭제 대상 선택. 체크박스 또는 스페이스 키로 선택하거나 해제합니다.");
		tree.addMouseListener(new MouseAdapter() {
			@Override
			public void mouseClicked(MouseEvent event) {
				TreePath path = tree.getPathForLocation(event.getX(), event.getY());
				if (path != null && SwingUtilities.isLeftMouseButton(event) && event.getClickCount() == 1
						&& event.getX() < tree.getPathBounds(path).x + BOX) {
					Toggle(path);
				}
			}
		});
		tree.registerKeyboardAction(e -> Toggle(tree.getSelectionPath()), KeyStroke.getKeyStroke("SPACE"), WHEN_FOCUSED);
		JScrollPane scroll = new JScrollPane(tree);
		scroll.setBorder(BorderFactory.createLineBorder(LINE));
		add(scroll);
	}

	void Load(Model data) {
		model = data;
		tree.setModel(new DefaultTreeModel(data.root));
		tree.expandRow(0);
		reset.setEnabled(true);
		Update();
	}

	Map<Project, Set<String>> Selections() {
		Map<Project, Set<String>> result = new LinkedHashMap<>();
		model.selections.forEach((project, paths) -> result.put(project, Collections.unmodifiableSet(new LinkedHashSet<>(paths))));
		return Collections.unmodifiableMap(result);
	}

	private void Toggle(TreePath path) {
		if (path == null || model == null) {
			return;
		}
		Node node = (Node)path.getLastPathComponent();
		if (node.CanToggle()) {
			model.Select(node, false);
			Update();
		}
	}

	private void Update() {
		count.setText("삭제 선택    파일 " + model.files + "개  ·  폴더 " + model.directories + "개");
		notice.setForeground(model.changed == 0 ? MUTED : WARNING);
		notice.setText(model.changed == 0 ? "선택을 바꾸면 다시 빌드하고 검증합니다." : "선택이 변경되어 적용 전에 다시 빌드하고 검증합니다.");
		onChange.run();
		tree.repaint();
	}

	// 화면 배율에 따라 한글과 파일명 끝이 잘리지 않도록 여백을 둠
	private static final class TreeLabel extends JLabel {
		private static final long serialVersionUID = 1L;

		TreeLabel(float size, Color color) {
			setFont(ScreenFont.REGULAR.deriveFont(size));
			setForeground(color);
			putClientProperty("html.disable", true);
		}

		@Override
		public Dimension getPreferredSize() {
			Dimension size = super.getPreferredSize();
			size.width += 6 + getText().length() / 2;
			return size;
		}
	}

	private final class Row extends JPanel implements TreeCellRenderer {
		private static final long serialVersionUID = 1L;
		private boolean partial;
		private final JCheckBox box = new JCheckBox() {
			private static final long serialVersionUID = 1L;
			@Override
			protected void paintComponent(Graphics g) {
				super.paintComponent(g);
				if (partial) {
					g.setColor(isEnabled() ? INK : MUTED);
					g.fillRect((getWidth() - 8) / 2, (getHeight() - 2) / 2, 8, 2);
				}
			}
		};
		private final JLabel name = new TreeLabel(13, INK);
		private final JLabel reason = new TreeLabel(12, MUTED);

		Row() {
			super(new BorderLayout(6, 0));
			box.setPreferredSize(new Dimension(BOX, 24));
			box.setHorizontalAlignment(SwingConstants.CENTER);
			box.setOpaque(false);
			add(box, BorderLayout.WEST);
			add(name);
			add(reason, BorderLayout.EAST);
		}

		@Override
		public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded,
				boolean leaf, int row, boolean focus) {
			if (!(value instanceof Node)) {
				return this;
			}
			Node node = (Node)value;
			setBackground(selected ? new Color(0xE7F2EC) : Color.WHITE);
			boolean group = node.entry == null;
			boolean folder = group || node.entry.directory;
			boolean removing = !group && model.selections.get(node.project).contains(node.path);
			box.setEnabled(node.CanToggle());
			box.setSelected(node.checked > 0 && node.checked == node.total);
			partial = node.checked > 0 && node.checked < node.total;
			name.setIcon(UIManager.getIcon(!folder ? "Tree.leafIcon" : expanded ? "Tree.openIcon" : "Tree.closedIcon"));
			name.setFont(folder ? ScreenFont.BOLD : ScreenFont.REGULAR);
			name.setText(node.toString());
			reason.setForeground(removing ? WARNING : MUTED);
			// 보호 항목이 있어 폴더 자체를 삭제할 수 없는 경우에도 선택 가능한 하위 항목의 상태를 표시
			String selectedCount = folder && node.selectable > 0 ? "    선택 " + node.selected + " / " + node.selectable : "";
			if (node.individualSelected > 0) {
				selectedCount += "    개별 삭제 " + node.individualSelected + "개";
			}
			if (group) {
				String path = node.project == null ? "" : node.project.root.toString();
				reason.setText(selectedCount + "    " + (path.length() <= 60 ? path : "…" + path.substring(path.length() - 56)));
			} else {
				String state = node.entry.selectable ? removing ? "삭제" : "유지" : removing ? "필수 삭제" : "보호";
				reason.setText("  " + state + "  ·  " + node.entry.reason + selectedCount);
			}
			return this;
		}
	}
}
