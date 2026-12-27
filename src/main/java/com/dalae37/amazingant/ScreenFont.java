package com.dalae37.amazingant;

import java.awt.*;
import java.io.*;
import java.util.ArrayList;
import javax.swing.*;
import javax.swing.plaf.FontUIResource;

final class ScreenFont {
	static final int SIZE = 13;
	static final Font REGULAR = Load("NanumBarunGothic.ttf", Font.PLAIN);
	static final Font BOLD = Load("NanumBarunGothicBold.ttf", Font.BOLD);

	private static Font Load(String name, int style) {
		try (InputStream in = ScreenFont.class.getResourceAsStream("fonts/" + name)) {
			if (in == null) {
				throw new FileNotFoundException(name);
			}
			return Font.createFont(Font.TRUETYPE_FONT, in).deriveFont(style, (float)SIZE);
		} catch (IOException | FontFormatException e) {
			// 내장 글꼴을 읽지 못해도 오류 안내와 빌드 로그는 확인할 수 있도록 처리
			return new Font(Font.DIALOG, style, SIZE);
		}
	}

	static void Configure() {
		// 설정과 상세 화면을 나중에 열어도 같은 글꼴을 사용하도록 화면 생성 전에 적용
		FontUIResource regular = new FontUIResource(REGULAR), bold = new FontUIResource(BOLD);
		for (Object key : new ArrayList<>(UIManager.getLookAndFeelDefaults().keySet())) {
			String name = key.toString();
			if (name.endsWith("font") || name.endsWith("Font")) {
				Font font = UIManager.getFont(key);
				if (font != null) {
					UIManager.put(key, font.isBold() ? bold : regular);
				}
			}
		}
	}
}
