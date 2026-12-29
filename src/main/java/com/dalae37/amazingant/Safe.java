package com.dalae37.amazingant;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.*;
import org.w3c.dom.*;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

final class Safe {
	static final int MB = 1024 * 1024;
	static final Set<String> SCM = new HashSet<>(Arrays.asList(".git", ".hg", ".svn", ".bzr", "CVS", "_darcs"));
	private static final Pattern SECRET = Pattern.compile("(?i)(password|passwd|pwd|secret|token|api[._-]?key|access[._-]?key|authorization|credential|private[ _-]?key|bearer\\s|://[^\\s/]+@|비밀번호|암호)");
	private static final char[] HEX = "0123456789abcdef".toCharArray();

	static String Redact(String s) {
		if (s == null) {
			return "";
		}
		StringJoiner lines = new StringJoiner("\n");
		for (String line : s.split("\\r?\\n", -1)) {
			lines.add(SECRET.matcher(line).find() ? "[민감정보 포함 행 생략]" : line);
		}
		return lines.toString();
	}

	static String Error(Exception e) {
		return Redact(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
	}

	static void Check() {
		if (Thread.currentThread().isInterrupted()) {
			throw new CancellationException();
		}
	}

	static byte[] Read(InputStream in, int limit) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		byte[] buffer = new byte[8192];
		int n;
		while ((n = in.read(buffer)) != -1) {
			Check();
			if (out.size() + n > limit) {
				throw new IOException("파일 크기 제한 초과");
			}
			out.write(buffer, 0, n);
		}
		return out.toByteArray();
	}

	static byte[] Read(Path file) throws IOException {
		try (InputStream in = Files.newInputStream(file)) {
			return Read(in, 2 * MB);
		}
	}

	// build.xml과 JAR 내부의 pom.xml을 읽을 때 외부 엔티티를 통한 파일 및 URL 참조 차단
	static Element Xml(byte[] data) throws IOException {
		try {
			DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
			factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
			factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
			factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
			factory.setXIncludeAware(false);
			factory.setExpandEntityReferences(false);
			DocumentBuilder builder = factory.newDocumentBuilder();
			builder.setErrorHandler(new DefaultHandler());
			return builder.parse(new ByteArrayInputStream(data)).getDocumentElement();
		} catch (ParserConfigurationException | SAXException e) {
			throw new IOException("XML 형식 오류 또는 금지된 DOCTYPE / 외부 엔티티");
		}
	}

	static List<Element> Children(Element parent) {
		List<Element> children = new ArrayList<>();
		for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
			if (n instanceof Element) {
				children.add((Element)n);
			}
		}
		return children;
	}

	static MessageDigest Digest() {
		try {
			return MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	static String Hex(byte[] bytes) {
		StringBuilder text = new StringBuilder();
		for (byte b : bytes) {
			text.append(HEX[(b & 255) >>> 4]).append(HEX[b & 15]);
		}
		return text.toString();
	}

	static String Hash(Path file) throws IOException {
		MessageDigest digest = Digest();
		try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
			int n;
			byte[] bytes = new byte[65536];
			while ((n = in.read(bytes)) != -1) {
				Check();
				digest.update(bytes, 0, n);
			}
		}
		return Hex(digest.digest());
	}

	static String Relative(String input) throws IOException {
		String path = input.replace('\\', '/');
		if (path.isEmpty() || path.startsWith("/") || path.contains(":") || path.contains("$")
				|| path.matches("(?s).*[\\x00-\\x1f].*")) {
			throw new IOException("허용되지 않는 경로 또는 미해결 변수 " + input);
		}
		for (String part : path.split("/")) {
			if (part.equals("..") || SCM.stream().anyMatch(part::equalsIgnoreCase) || part.endsWith(" ") || part.endsWith(".") && !part.equals(".")) {
				throw new IOException("경로 순회 또는 보호 경로 " + input);
			}
		}
		if (path.length() > 4096) {
			throw new IOException("경로 길이 제한 초과");
		}
		String normalized = Paths.get(path).normalize().toString().replace('\\', '/');
		return normalized.isEmpty() ? "." : normalized;
	}

	static Path Local(Path root, String name) throws IOException {
		Path file = root.resolve(Relative(name)).normalize();
		if (!file.startsWith(root)) {
			throw new IOException("프로젝트 외부 경로");
		}
		// 중간 디렉터리가 프로젝트 외부를 가리킬 수 있으므로 상위 경로의 심볼릭 링크도 확인
		for (Path p = file; p != null && p.startsWith(root); p = p.getParent()) {
			if (Files.isSymbolicLink(p)) {
				throw new IOException("심볼릭 링크 경로 " + name);
			}
		}
		return file;
	}

	static boolean Skip(Path path) {
		String name = path.getFileName().toString();
		return SCM.stream().anyMatch(name::equalsIgnoreCase) || name.equalsIgnoreCase(".gradle");
	}

	// 형상관리 정보와 캐시는 내부를 열지 않음. 설정 전환 시 빈 폴더만 지울 수 있도록 자식부터 반환
	static List<Path> Paths(Path root, List<Path> protectedPaths) throws IOException {
		List<Path> paths = new ArrayList<>();
		Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
			private boolean Keep(Path path) {
				Check();
				if (!Skip(path)) {
					return false;
				}
				if (protectedPaths != null) {
					protectedPaths.add(path);
				}
				return true;
			}

			@Override
			public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attr) {
				return Keep(dir) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attr) throws IOException {
				if (!Keep(file)) {
					if (!attr.isRegularFile() || attr.isSymbolicLink()) {
						throw new IOException("일반 파일이 아닌 경로 " + file);
					}
					paths.add(file);
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
				if (error != null) {
					throw error;
				}
				paths.add(dir);
				return FileVisitResult.CONTINUE;
			}
		});
		return paths;
	}

	// 디렉터리 순서와 수정 시각에 관계없이 파일 경로와 내용을 함께 확인
	static String Snapshot(Path root, Path copy) throws IOException {
		return Snapshot(root, copy, Collections.emptySet(), Collections.emptyMap());
	}

	static String Snapshot(Path root, Path copy, Set<Path> created, Map<Path, Path> moved) throws IOException {
		TreeMap<String, String> entries = new TreeMap<>();
		Collect(root, copy, created, entries, null);
		// 임시로 옮긴 파일과 .settings의 하위 폴더까지 원래 경로에 대입하여 전환 전 상태와 비교
		for (Map.Entry<Path, Path> entry : moved.entrySet()) {
			Collect(entry.getValue(), null, Collections.emptySet(), entries, root.relativize(entry.getKey()));
		}
		MessageDigest hash = Digest();
		entries.forEach((key, value) -> hash.update((key + "\0" + value + "\0").getBytes(StandardCharsets.UTF_8)));
		return Hex(hash.digest());
	}

	private static void Collect(Path root, Path copy, Set<Path> created, Map<String, String> entries, Path original) throws IOException {
		if (!root.toRealPath().equals(root)) {
			throw new IOException("원본 경로 변경");
		}
		Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
			private void Add(Path relative, String value) throws IOException {
				Path path = original == null ? relative : original.resolve(relative);
				if (entries.put(path.toString(), value) != null) {
					throw new IOException("전환 중 파일이 다시 생성됨 " + path);
				}
			}

			@Override
			public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attr) throws IOException {
				Check();
				if (original != null && (Skip(dir) || !dir.equals(dir.toRealPath()))) {
					throw new IOException("전환 중 설정 폴더 변경 " + original);
				}
				if (Skip(dir) && !root.equals(dir)) {
					return FileVisitResult.SKIP_SUBTREE;
				}
				Path rel = root.relativize(dir);
				// 전환 중 생성한 lib 폴더 자체만 제외하고 다른 작업이 추가한 파일은 검사
				if (!created.contains(dir)) {
					Add(rel, "D");
				}
				if (copy != null) {
					Files.createDirectories(copy.resolve(rel));
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attr) throws IOException {
				Check();
				if (Skip(file) && original == null || created.contains(file)) {
					return FileVisitResult.CONTINUE;
				}
				if (!attr.isRegularFile() || attr.isSymbolicLink()) {
					throw new IOException("일반 파일이 아닌 경로 " + file);
				}
				Path rel = root.relativize(file);
				// 사본 생성 중 원본이 변경될 수 있어 실제 빌드에 사용할 사본 기준으로 해시 계산
				Path input = copy == null ? file : Files.copy(file, copy.resolve(rel), LinkOption.NOFOLLOW_LINKS);
				Add(rel, Hash(input));
				return FileVisitResult.CONTINUE;
			}
		});
	}

	// 호출자가 만든 임시 디렉터리에서만 사용
	static void RemoveTree(Path temp) throws IOException {
		if (!Files.exists(temp, LinkOption.NOFOLLOW_LINKS)) {
			return;
		}
		Files.walkFileTree(temp, new SimpleFileVisitor<Path>() {
			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attr) throws IOException {
				Files.delete(file);
				return FileVisitResult.CONTINUE;
			}
			@Override
			public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
				if (error != null) {
					throw error;
				}
				Files.delete(dir);
				return FileVisitResult.CONTINUE;
			}
		});
	}
}
