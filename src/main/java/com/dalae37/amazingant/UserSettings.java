package com.dalae37.amazingant;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Properties;

final class UserSettings {
	private final Path file;
	private final Properties values = new Properties();

	UserSettings(Path file) {
		this.file = file.toAbsolutePath().normalize();
	}

	private int Number(String name, int min, int max, int fallback) {
		try {
			int value = Integer.parseInt(values.getProperty(name, ""));
			return value >= min && value <= max ? value : fallback;
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	private boolean Flag(String name, boolean fallback) {
		String value = values.getProperty(name);
		return "true".equals(value) || !"false".equals(value) && fallback;
	}

	private void CheckPath() throws IOException {
		if (Files.isSymbolicLink(file.getParent()) || Files.isSymbolicLink(file)) {
			throw new IOException("설정 경로에 심볼릭 링크를 사용할 수 없습니다.");
		}
	}

	private Properties Read() throws IOException {
		CheckPath();
		Properties saved = new Properties();
		if (Files.notExists(file)) {
			return saved;
		}
		if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 65536) {
			throw new IOException("설정 파일 형식 또는 크기 확인 필요");
		}
		try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			saved.load(reader);
		} catch (IllegalArgumentException e) {
			throw new IOException("설정 파일 형식 확인 필요", e);
		}
		return saved;
	}

	void Load(Project.Options options) throws IOException {
		Properties saved = Read();
		values.clear();
		values.putAll(saved);
		options.jdk = values.getProperty("jdk", options.jdk);
		if (!BundledTools.INCLUDED) {
			options.ant = values.getProperty("ant", "");
			options.gradle = values.getProperty("gradle", "");
		}
		options.target = values.getProperty("target", "");
		options.timeout = Number("timeout", 1, 86400, options.timeout);
		options.strict = Flag("strict", false);
		options.mode = Project.Mode.SKIP.name().equals(values.getProperty("mode")) ? Project.Mode.SKIP : Project.Mode.BUILD;
		options.encodings.clear();
		for (String key : values.stringPropertyNames()) {
			if (key.matches("encoding[.][a-f0-9]{64}") && SourceEncoding.CHOICES.contains(values.getProperty(key))) {
				options.encodings.put(key, values.getProperty(key));
			}
		}
	}

	String ProjectFolder() {
		return values.getProperty("projectFolder", "");
	}

	void Save(Project.Options options, String projectFolder) throws IOException {
		CheckPath();
		Properties next = new Properties();
		next.setProperty("jdk", options.jdk);
		if (BundledTools.INCLUDED) {
			// 두 버전을 함께 실행해도 비내장판에서 마지막으로 저장한 설치 경로 유지
			Properties current = Read();
			for (String key : new String[]{"ant", "gradle"}) {
				if (current.containsKey(key)) {
					next.setProperty(key, current.getProperty(key));
				}
			}
		} else {
			next.setProperty("ant", options.ant);
			next.setProperty("gradle", options.gradle);
		}
		next.setProperty("target", options.target);
		next.setProperty("timeout", Integer.toString(options.timeout));
		next.setProperty("strict", Boolean.toString(options.strict));
		next.setProperty("mode", options.mode.name());
		next.setProperty("projectFolder", projectFolder);
		next.putAll(options.encodings);
		Files.createDirectories(file.getParent());
		Path temp = Files.createTempFile(file.getParent(), "settings-", ".tmp");
		try {
			try (Writer out = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
				next.store(out, "AmazingAnt");
			}
			if (Files.size(temp) > 65536) {
				throw new IOException("설정 파일 크기 초과");
			}
			// 임시 파일에 모두 기록한 후 교체하여 저장 실패 시 이전 설정 유지
			try {
				Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
			}
			values.clear();
			values.putAll(next);
		} finally {
			Files.deleteIfExists(temp);
		}
	}
}
