package com.dalae37.amazingant;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

final class EclipseJUnit {
	private static final String START = "(?<![\\p{javaJavaIdentifierPart}.])", DOT = "\\s*\\.\\s*+";
	private enum Api {
		JUNIT("JUnit 4", "org" + DOT + "junit" + DOT + "(?!(?:jupiter|platform|vintage)\\b)",
				"org/junit/Test.class", "org/junit/Assert.class"),
		LEGACY("JUnit (junit.framework)", "junit" + DOT + "(?:framework|extensions|runner|textui)" + DOT,
				"junit/framework/TestCase.class"),
		HAMCREST("Hamcrest", "org" + DOT + "hamcrest" + DOT, "org/hamcrest/Matcher.class"),
		MATCHERS("Hamcrest Matchers", "org" + DOT + "hamcrest" + DOT + "Matchers\\b", "org/hamcrest/Matchers.class");

		final String label;
		final Pattern reference;
		final String[] classes;

		Api(String label, String pattern, String... classes) {
			this.label = label;
			this.reference = Pattern.compile(START + pattern);
			this.classes = classes;
		}
	}

	boolean present;
	private final Map<Api, String> sources = new EnumMap<>(Api.class);
	private final List<String> details = new ArrayList<>();

	String Summary() {
		return present ? "Eclipse JUnit 4\n" + String.join("\n", details) : "";
	}

	// 주석, 문자열 및 텍스트 블록 안에 적힌 클래스명은 컴파일 의존성에서 제외
	private static String Code(String text) {
		StringBuilder code = new StringBuilder(text.length());
		for (int i = 0; i < text.length();) {
			char c = text.charAt(i++);
			if (c == '/' && text.startsWith("/", i)) {
				while (i < text.length() && text.charAt(i) != '\n' && text.charAt(i) != '\r') {
					i++;
				}
			} else if (c == '/' && text.startsWith("*", i)) {
				int end = text.indexOf("*/", i + 1);
				i = end < 0 ? text.length() : end + 2;
			} else if (c == '"' || c == '\'') {
				String end = c == '"' && text.startsWith("\"\"", i) ? "\"\"\"" : String.valueOf(c);
				i += end.length() - 1;
				while (i < text.length() && !text.startsWith(end, i)) {
					i += text.charAt(i) == '\\' ? 2 : 1;
				}
				i += end.length();
			} else {
				code.append(c);
				continue;
			}
			code.append(' ');
		}
		return code.toString();
	}

	// 인코딩 검사에서 javac의 포함 및 제외 조건을 통과한 소스만 전달받음
	void Inspect(String path, String text) {
		if (!present || !text.contains("junit") && !text.contains("hamcrest")) {
			return;
		}
		String code = Code(text);
		for (Api api : Api.values()) {
			if (api.reference.matcher(code).find()) {
				sources.putIfAbsent(api, path);
			}
		}
	}

	// 파일명만으로 버전을 추정하지 않고 JAR 안에 있는 클래스 경로를 확인
	private void Find(Path file, String name, Map<Api, Set<String>> found) {
		Safe.Check();
		try {
			if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 512L * Safe.MB) {
				return;
			}
			try (ZipFile zip = new ZipFile(file.toFile())) {
				if (zip.size() > 50000) {
					return;
				}
				for (Api api : sources.keySet()) {
					if (Arrays.stream(api.classes).allMatch(item -> zip.getEntry(item) != null)) {
						found.computeIfAbsent(api, key -> new TreeSet<>()).add(name);
					}
				}
			}
		} catch (IOException | IllegalArgumentException ignored) {
			// 손상 및 누락 내역은 전체 라이브러리 검사에서 표시
		}
	}

	void Scan(Project p) throws IOException {
		if (!present) {
			return;
		}
		if (sources.isEmpty()) {
			details.add("Ant 컴파일 대상에 참조 없음  ·  테스트용 컨테이너만으로 클래스패스를 추가하지 않습니다.");
			return;
		}
		Map<Api, Set<String>> existing = new EnumMap<>(Api.class), candidates = new EnumMap<>(Api.class);
		for (String name : p.classpath) {
			Find(p.eclipse.copies.getOrDefault(name, Safe.Local(p.root, name)), name, existing);
		}
		Path lib = Safe.Local(p.root, "lib");
		if (existing.size() < sources.size() && Files.isDirectory(lib, LinkOption.NOFOLLOW_LINKS)) {
			for (Path file : Safe.Paths(lib, null)) {
				String name = p.root.relativize(file).toString().replace(File.separatorChar, '/');
				if (name.toLowerCase(Locale.ROOT).endsWith(".jar") && !p.classpath.contains(name)) {
					Find(file, name, candidates);
				}
			}
		}

		// 클래스패스에 없는 항목만 승인 대상으로 추가하고 후보가 여러 개면 임의로 선택하지 않음
		for (Api api : sources.keySet()) {
			String label = api.label + "  " + sources.get(api);
			if (existing.containsKey(api)) {
				details.add(label + "  →  기존 클래스패스 유지  " + existing.get(api));
				continue;
			}
			Set<String> matches = candidates.getOrDefault(api, Collections.emptySet());
			if (matches.size() == 1) {
				String name = matches.iterator().next();
				if (!p.classpath.contains(name)) {
					p.eclipse.Add(p, Safe.Local(p.root, name), false);
				}
				details.add(label + "  →  승인 후 추가  " + name);
			} else {
				String location = ".classpath  ·  org.eclipse.jdt.junit.JUNIT_CONTAINER/4  ·  " + sources.get(api);
				String reason = api.label + (matches.isEmpty() ? " JAR 누락. 컴파일 대상 소스에서 참조하지만 클래스패스와 lib에서 찾지 못했습니다."
						: " JAR 후보가 여러 개라 추가하지 않았습니다.  " + matches);
				String fix = matches.isEmpty() ? "기존 프로젝트에서 사용한 " + api.label + " JAR을 lib에 넣거나 .classpath에 kind=\"lib\"로 경로를 지정하세요."
						: "기존 빌드에서 사용한 버전을 확인하고 후보 중 한 파일의 경로를 .classpath의 kind=\"lib\" 항목에 지정하세요.";
				details.add(p.Issue(false, location, reason, fix));
			}
		}
	}
}
