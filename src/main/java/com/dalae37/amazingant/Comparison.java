package com.dalae37.amazingant;

import java.io.*;
import java.nio.file.*;
import java.util.*;

final class Comparison {
	static final String BINARY = "바이너리 동일", CONTENT = "내부 콘텐츠 동일";
	static final String ENCODING = "소스 인코딩 차이";
	static final class Result {
		String left, right;
		final Set<String> types = new LinkedHashSet<>();
		final List<String> differences = new ArrayList<>(), packaging = new ArrayList<>(), files = new ArrayList<>();
		final List<String> encodings = new ArrayList<>();
		String classpath = "확인 불가 (JAR만으로는 컴파일 클래스패스를 알 수 없음)";

		// 내부 콘텐츠가 같아도 엄격 검증에서는 JAR 전체의 SHA-256까지 일치해야 함
		boolean Success(boolean strict) {
			return types.isEmpty() && (!strict || left.equals(right));
		}

		String Status() {
			if (!types.isEmpty()) {
				return String.join(", ", types);
			}
			return !encodings.isEmpty() ? ENCODING : left.equals(right) ? BINARY : CONTENT;
		}

		String Summary() {
			return Status() + "\n기준 SHA-256  " + left + "\n비교 SHA-256  " + right
					+ "\n컴파일 클래스패스  " + classpath + "\n\n" + String.join("\n", packaging)
					+ (encodings.isEmpty() ? "" : "\n\n" + ENCODING + " (" + encodings.size() + ")\n" + String.join("\n", encodings))
					+ "\n\n" + String.join("\n", differences) + "\n\n" + String.join("\n", files);
		}
	}

	static Result Compare(Path left, Path right) throws IOException {
		return Compare(left, right, null);
	}

	static Result Compare(Path left, Path right, SourceEncoding plan) throws IOException {
		Archive a = Archive.Read(left, false, plan == null), b = Archive.Read(right, false, plan == null);
		// 프로젝트 빌드는 승인된 소스의 변환 전·후 바이트가 각각 일치할 때만 인코딩 차이로 인정
		Map<String, String> approved = new HashMap<>();
		if (plan != null) {
			for (SourceEncoding.Change change : plan.changes.values()) {
				approved.put(change.before + change.after, change.description);
			}
		}
		Result result = new Result();
		result.left = a.hash;
		result.right = b.hash;
		if (!a.order.equals(b.order)) {
			result.packaging.add("압축 순서 또는 디렉터리·항목 구성 차이");
		}
		if (!a.tools.equals(b.tools)) {
			result.packaging.add("빌드 도구 속성  " + a.tools + " → " + b.tools);
		}
		Set<String> names = new TreeSet<>(a.files.keySet());
		names.addAll(b.files.keySet());
		int times = 0, methods = 0;
		for (String name : names) {
			Archive.Entry x = a.files.get(name), y = b.files.get(name);
			boolean nested = name.toLowerCase(Locale.ROOT).endsWith(".jar");
			boolean source = name.endsWith(".java");
			String kind = source ? "소스" : nested ? "라이브러리" : name.endsWith(".class") ? "클래스"
					: name.equals("META-INF/MANIFEST.MF") ? "Manifest" : "리소스";
			String info = kind + "  " + name + "  " + x;
			if (x != null && y != null) {
				if (x.time != y.time) {
					times++;
				}
				if (x.method != y.method) {
					methods++;
				}
				if (x.hash.equals(y.hash)) {
					result.files.add(info);
					continue;
				}
				if (source) {
					String description = approved.get(x.hash + y.hash);
					if (plan == null && x.textHash != null && x.textHash.equals(y.textHash) && !x.encoding.equals(y.encoding)) {
						description = x.encoding + " → " + y.encoding + " (추정)";
					}
					if (description != null) {
						result.encodings.add(name + "  " + description + "  |  SHA-256  " + x.hash + " → " + y.hash);
						continue;
					}
				}
				// 빌드 도구 속성을 제외한 Manifest 값이 같으면 줄바꿈이나 속성 순서 차이는 별도 표시
				if ("Manifest".equals(kind) && a.manifest.equals(b.manifest)) {
					result.packaging.add("Manifest 직렬화 또는 도구 속성 차이");
					continue;
				}
			}
			result.types.add(kind + " 불일치");
			String reason = x == null ? "추가" : y == null ? "누락" : "변경";
			if (source && x != null && y != null) {
				reason = plan == null && (x.textHash == null || y.textHash == null) ? "인코딩 판별 불가" : "내용 변경";
			}
			result.differences.add(reason + "  " + info + " → " + y);
		}
		Set<String> keys = new TreeSet<>(a.manifest.keySet());
		keys.addAll(b.manifest.keySet());
		for (String key : keys) {
			String x = a.manifest.get(key), y = b.manifest.get(key);
			if (!Objects.equals(x, y)) {
				result.types.add("Manifest 불일치");
				result.differences.add("Manifest  " + key + "  " + x + " → " + y);
			}
		}
		if (times > 0) {
			result.packaging.add("타임스탬프 차이 " + times + "건");
		}
		if (methods > 0) {
			result.packaging.add("압축 방식 차이 " + methods + "건");
		}
		if (result.packaging.isEmpty() && result.encodings.isEmpty() && !a.hash.equals(b.hash) && result.types.isEmpty()) {
			result.packaging.add("ZIP 헤더·추가 필드 또는 압축 데이터 차이");
		}
		return result;
	}
}
