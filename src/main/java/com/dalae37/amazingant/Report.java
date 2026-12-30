package com.dalae37.amazingant;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

final class Report {
	// 설정 폴더에서 일부 파일만 선택한 경우 해당 파일의 실제 삭제 경로만 기록
	private static Collection<String> Removed(Project p, Set<String> settings) {
		if (p.appliedPath == null) {
			return Collections.emptyList();
		}
		if (p.clean == null) {
			return settings;
		}
		List<String> deleted = new ArrayList<>();
		for (String path : p.clean.selected) {
			String name = path;
			while (!settings.contains(name) && name.contains("/")) {
				name = name.substring(0, name.lastIndexOf('/'));
			}
			if (settings.contains(name)) {
				deleted.add(path);
			}
		}
		return deleted;
	}

	private static Map<String, Object> Row(Project p) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("프로젝트명", p.name);
		row.put("경로", p.root);
		row.put("분석 상태", p.Analysis());
		row.put("Target", p.target);
		row.put("JAR", p.jar);
		row.put("분석 결과", p.Summary());
		row.put("수동 검토", p.review);
		row.put("전환 전 확인", p.warnings);
		row.put("IDE 라이브러리", p.ide.Summary());
		row.put("JUnit 4", p.junit.Summary());
		row.put("JAR Class-Path", p.dependencies.Summary());
		row.put("강제 전환", p.forced);
		row.put("컴파일러 확장 승인", p.factoryApproved);
		row.put("라이브러리 개수", p.libraries.size());
		List<Map<String, Object>> libraries = new ArrayList<>();
		for (Libraries.Library lib : p.libraries) {
			Map<String, Object> item = new LinkedHashMap<>();
			item.put("파일명", Paths.get(lib.path).getFileName());
			item.put("경로", lib.path);
			item.put("크기", lib.size);
			item.put("SHA-256", lib.hash);
			item.put("groupId", lib.group);
			item.put("artifactId", lib.artifact);
			item.put("version", lib.version);
			item.put("근거", lib.evidence);
			item.put("Manifest", lib.manifest);
			item.put("상태", lib.status);
			item.put("클래스패스", lib.used);
			item.put("어노테이션 프로세서 경로", p.factory.jars.contains(lib.path));
			libraries.add(item);
		}
		row.put("라이브러리", libraries);
		row.put("충돌", p.conflicts);
		row.put("Eclipse .classpath", p.eclipse.Summary());
		row.put("Eclipse JAR 승인", p.eclipseApproved);
		row.put("Eclipse .factorypath", p.factory.Summary());
		row.put("어노테이션 프로세서 승인", p.factoryApproved);
		row.put("Eclipse 실행 설정", p.launch.Summary());
		row.put("복사한 JAR", p.appliedPath == null ? Collections.emptyList() : p.eclipse.copies.keySet());
		row.put("Ant 빌드", p.ant);
		row.put("Ant 실패 사유", p.antFailure);
		row.put("Gradle 빌드", p.gradle);
		row.put("Gradle 실패 사유", p.gradleFailure);
		row.put("Ant 인코딩", p.encoding);
		row.put("컴파일 인코딩", p.charset.target);
		row.put("인코딩 검사", p.charset.Summary());
		row.put("소스 인코딩 변환 승인", p.encodingApproved);
		row.put("검증 생략", p.skipped);
		row.put("비교 결과", p.Status());
		row.put("엄격 검증", p.strict);
		row.put("검증 성공", p.verified);
		row.put("사유", p.reason);
		row.put("기준 SHA-256", p.result == null ? "" : p.result.left);
		row.put("비교 SHA-256", p.result == null ? "" : p.result.right);
		row.put("컴파일 클래스패스", p.result == null ? "" : p.result.classpath);
		row.put("포장 차이", p.result == null ? Collections.emptyList() : p.result.packaging);
		row.put("JAR 소스 인코딩 차이", p.result == null ? Collections.emptyList() : p.result.encodings);
		row.put("변환한 소스", p.appliedPath == null ? Collections.emptyList() : p.charset.details);
		row.put("불일치 파일", p.result == null ? Collections.emptyList() : p.result.differences);
		row.put("적용 상태", p.applied);
		row.put("적용 경로", p.appliedPath == null ? "" : p.appliedPath);
		row.put("Ant 백업 경로", p.backupPath == null ? "" : p.backupPath);
		row.put("삭제한 Ant 설정", Removed(p, p.antFiles));
		row.put("삭제한 Eclipse 설정", Removed(p, p.eclipseFiles));
		row.put("Clean Project", p.cleanRequested || p.clean != null);
		row.put("정리한 파일", p.appliedPath == null || p.clean == null ? Collections.emptyList() : p.clean.files);
		row.put("정리한 폴더", p.appliedPath == null || p.clean == null ? Collections.emptyList() : p.clean.directories);
		return row;
	}

	private static String Json(Object value) {
		if (value instanceof Number || value instanceof Boolean) {
			return value.toString();
		}
		if (value instanceof Map) {
			StringJoiner out = new StringJoiner(",", "{", "}");
			((Map<?, ?>)value).forEach((k, v) -> out.add(Json(k) + ":" + Json(v)));
			return out.toString();
		}
		if (value instanceof Collection) {
			return ((Collection<?>)value).stream().map(Report::Json).collect(Collectors.joining(",", "[", "]"));
		}
		StringBuilder text = new StringBuilder("\"");
		for (char c : Safe.Redact(value.toString()).toCharArray()) {
			if (c == '\\' || c == '"') {
				text.append('\\');
			}
			if (c < 32) {
				text.append(String.format("\\u%04x", (int)c));
			} else {
				text.append(c);
			}
		}
		return text.append('"').toString();
	}

	private static String Csv(Object value) {
		String text = value instanceof Collection ? ((Collection<?>)value).stream()
				.map(Object::toString).collect(Collectors.joining("\n")) : value.toString();
		text = Safe.Redact(text);
		String trimmed = text.trim();
		// Excel에서 프로젝트명이나 파일 경로 등을 수식으로 해석하지 않도록 처리
		if (!trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0)) >= 0) {
			text = "'" + text;
		}
		return "\"" + text.replace("\"", "\"\"") + "\"";
	}

	static void Save(Path path, List<Project> projects) throws IOException {
		boolean csv = path.toString().toLowerCase(Locale.ROOT).endsWith(".csv");
		try (BufferedWriter out = Files.newBufferedWriter(path, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW)) {
			out.write(csv ? "\ufeff" : "[\n");
			boolean first = true;
			for (Project p : projects) {
				Safe.Check();
				Map<String, Object> row = Row(p);
				if (csv) {
					if (first) {
						out.write(String.join(",", row.keySet()) + "\r\n");
					}
					out.write(row.values().stream().map(Report::Csv).collect(Collectors.joining(",")) + "\r\n");
				} else {
					out.write((first ? "" : ",\n") + Json(row));
				}
				first = false;
			}
			if (!csv) {
				out.write("\n]\n");
			}
		}
	}
}
