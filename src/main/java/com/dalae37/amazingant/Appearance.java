package com.dalae37.amazingant;

import java.awt.*;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.plaf.basic.BasicProgressBarUI;
import javax.swing.table.DefaultTableCellRenderer;

final class Appearance {
	static final Color INK = new Color(0x20332F), MUTED = new Color(0x536963), LINE = new Color(0xD9E3DF);
	static final Color DARK = new Color(0x102C25), SURFACE = new Color(0xF4F7F6), ACCENT = new Color(0x187342);
	static final Color GOLD = new Color(0xFFC90E);

	static void Configure() {
		try {
			UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
		} catch (Exception ignored) {
			// 기본 Swing 테마 사용
		}
		ScreenFont.Configure();
		UIManager.put("FileChooser.openButtonText", "선택");
		UIManager.put("FileChooser.saveButtonText", "저장");
		UIManager.put("FileChooser.cancelButtonText", "취소");
		UIManager.put("OptionPane.okButtonText", "확인");
		UIManager.put("OptionPane.cancelButtonText", "취소");
		UIManager.put("OptionPane.yesButtonText", "예");
		UIManager.put("OptionPane.noButtonText", "아니요");
	}

	static JLabel Brand(JFrame frame) {
		List<Image> images = new ArrayList<>();
		for (String suffix : new String[]{"", "_256", "_128", "_64", "_32", "_16"}) {
			URL resource = Appearance.class.getResource("amazing-logo" + suffix + ".png");
			if (resource != null) {
				images.add(new ImageIcon(resource).getImage());
			}
		}
		JLabel title = new JLabel("<html><font color='#39B345'>Amazing</font><font color='#FFC90E'>Ant</font></html>");
		title.setFont(ScreenFont.BOLD.deriveFont(25f));
		if (!images.isEmpty()) {
			frame.setIconImages(images);
			Image logo = images.get(0);
			title.setIcon(new ImageIcon(logo.getScaledInstance(40, 40, Image.SCALE_SMOOTH)));
			title.setIconTextGap(13);
			if (System.getProperty("os.name", "").startsWith("Mac")) {
				// macOS Dock에만 모서리와 여백을 투명하게 처리한 아이콘 사용
				URL dock = Appearance.class.getResource("amazing-dock.png");
				DockIcon(dock == null ? logo : new ImageIcon(dock).getImage());
			}
		}
		return title;
	}

	private static void DockIcon(Image icon) {
		// Java 8은 Apple API, Java 9 이상은 표준 Taskbar API 사용
		try {
			boolean legacy = "1.8".equals(System.getProperty("java.specification.version"));
			Class<?> type = Class.forName(legacy ? "com.apple.eawt.Application" : "java.awt.Taskbar");
			Object app = type.getMethod(legacy ? "getApplication" : "getTaskbar").invoke(null);
			type.getMethod(legacy ? "setDockIconImage" : "setIconImage", Image.class).invoke(app, icon);
		} catch (ReflectiveOperationException | SecurityException ignored) {
			// Dock 아이콘을 지원하지 않는 환경에서는 창 아이콘만 사용
		}
	}

	static JLabel Label(String text, float size, Color color, boolean bold) {
		JLabel label = new JLabel(text);
		label.setFont((bold ? ScreenFont.BOLD : ScreenFont.REGULAR).deriveFont(size));
		label.setForeground(color);
		return label;
	}

	static JPanel Group(Component... items) {
		JPanel panel = new JPanel();
		panel.setOpaque(false);
		panel.setLayout(new BoxLayout(panel, BoxLayout.X_AXIS));
		for (Component item : items) {
			if (panel.getComponentCount() != 0) {
				panel.add(Box.createHorizontalStrut(10));
			}
			panel.add(item);
		}
		return panel;
	}

	static JPanel Bar(Color color, int vertical, int horizontal) {
		JPanel panel = new JPanel(new BorderLayout(12, 0));
		panel.setBackground(color);
		panel.setBorder(new EmptyBorder(vertical, horizontal, vertical, horizontal));
		return panel;
	}

	static final class Heading extends DefaultTableCellRenderer {
		private static final long serialVersionUID = 1L;
		@Override
		public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int col) {
			super.getTableCellRendererComponent(table, value, false, false, row, col);
			int index = table.convertColumnIndexToModel(col);
			setBackground(new Color(0xE7EEEA));
			setForeground(INK);
			setBorder(new EmptyBorder(0, 6, 0, 6));
			setHorizontalAlignment(index == 0 || index == 3 ? CENTER : LEFT);
			setFont(table.getTableHeader().getFont());
			if (!table.getRowSorter().getSortKeys().isEmpty()) {
				RowSorter.SortKey key = table.getRowSorter().getSortKeys().get(0);
				if (index == key.getColumn()) {
					setText(value + (key.getSortOrder() == SortOrder.ASCENDING ? " ↑" : " ↓"));
				}
			}
			return this;
		}
	}

	static void ProgressStyle(JProgressBar progress) {
		progress.setUI(new BasicProgressBarUI() {
			@Override
			protected Color getSelectionForeground() { return Color.WHITE; }
			@Override
			protected Color getSelectionBackground() { return INK; }
		});
		progress.setForeground(ACCENT);
		progress.setBackground(LINE);
		progress.setOpaque(true);
		progress.setBorderPainted(false);
		progress.setStringPainted(true);
		progress.setFont(ScreenFont.BOLD.deriveFont(12f));
		progress.setPreferredSize(new Dimension(156, 18));
		progress.setMaximumSize(progress.getPreferredSize());
	}

	static void Highlight(JButton button, boolean active) {
		button.setBackground(active ? ACCENT : Color.WHITE);
		button.setForeground(active ? Color.WHITE : INK);
	}

	static void Style(JButton button, Color color) {
		button.setBackground(color);
		button.setUI(new BasicButtonUI() {
			@Override
			public void paint(Graphics graphics, JComponent component) {
				Graphics2D g = (Graphics2D)graphics.create();
				g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				int w = component.getWidth() - 1, h = component.getHeight() - 1;
				Color background = component.getBackground();
				Color fill = component.isEnabled() ? background : SURFACE;
				if (button.getModel().isPressed()) {
					fill = fill.darker();
				} else if (button.getModel().isRollover() && component.isEnabled()) {
					fill = background == Color.WHITE ? new Color(0xEAF5ED) : fill.brighter();
				}
				g.setColor(fill);
				g.fillRoundRect(0, 0, w, h, 10, 10);
				g.setColor(button.hasFocus() ? GOLD : background == Color.WHITE ? new Color(0xC6D4CD) : fill);
				g.drawRoundRect(0, 0, w, h, 10, 10);
				g.dispose();
				super.paint(graphics, component);
			}

			@Override
			protected void paintText(Graphics g, AbstractButton b, Rectangle bounds, String text) {
				g.setColor(b.isEnabled() ? b.getForeground() : new Color(0x778781));
				g.drawString(text, bounds.x, bounds.y + g.getFontMetrics().getAscent());
			}
		});
		button.setBorder(new EmptyBorder(9, 16, 9, 16));
		button.setRolloverEnabled(true);
		button.setOpaque(false);
		button.setContentAreaFilled(false);
		button.setForeground(color == Color.WHITE ? INK : Color.WHITE);
		button.setFont(ScreenFont.BOLD);
	}
}
