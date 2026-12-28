package com.dalae37.amazingant;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.w3c.dom.Element;

final class EclipseClasspath {
	final Set<String> added = new LinkedHashSet<>();
	final Map<String, Path> copies = new LinkedHashMap<>();
	final Map<String, String> hashes = new LinkedHashMap<>();
	private final Map<Path, String> originals = new LinkedHashMap<>();
	private final Set<String> antOnly = new LinkedHashSet<>();
	private final List<String> details = new ArrayList<>();
	private boolean present;
	int libraryCopies;

	boolean NeedsApproval() {
		return !added.isEmpty() || libraryCopies > 0;
	}

	String Summary() {
		if (!present) {
			return "";
		}
		return "Eclipse .classpath\nAnt에만 있음 (유지)  " + antOnly
				+ "\nEclipse에서 추가  " + added + "\n외부 JAR 복사  " + libraryCopies + "개"
				+ (details.isEmpty() ? "" : "\n\n" + String.join("\n", details));
	}

	void Scan(Project p) throws IOException {
		Path file = Safe.Local(p.root, ".classpath");
		if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
			return;
		}
		present = true;
		antOnly.addAll(p.classpath);
		Element root;
		try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
			root = Safe.Xml(Safe.Read(in, 2 * Safe.MB));
		}
		if (!root.getTagName().equals("classpath")) {
			throw new IOException(".classpath XML 형식 확인 필요");
		}
		Set<String> seen = new HashSet<>();
		for (Element entry : Safe.Children(root)) {
			Safe.Check();
			String kind = entry.getAttribute("kind"), path = entry.getAttribute("path").replace('\\', '/');
			if (kind.equals("output") || kind.equals("src") && !path.startsWith("/")
					|| kind.equals("con") && path.split("/", 2)[0].equals("org.eclipse.jdt.launching.JRE_CONTAINER")) {
				continue;
			}
			if (!entry.getTagName().equals("classpathentry") || !kind.equals("lib")) {
				p.review.add("Eclipse 클래스패스 수동 확인  " + kind + "  " + path);
				continue;
			}
			if (!seen.add(path)) {
				continue;
			}
			try {
				Add(p, Resolve(p.root, path), false);
			} catch (IOException | IllegalArgumentException e) {
				String reason = ".classpath  " + path + "  " + Safe.Error(e);
				p.review.add(reason);
				details.add(reason);
			}
		}
		libraryCopies = copies.size();
	}

	// 외부 경로는 Eclipse 설정에서 명시한 JAR의 읽기에만 허용. 복사 위치는 프로젝트 안에서 별도로 결정
	static Path Resolve(Path root, String path) throws IOException {
		if (!path.toLowerCase(Locale.ROOT).endsWith(".jar") || path.startsWith("//")
				|| path.matches("(?s).*[;*$?<>|\"\\p{Cntrl}].*") || path.indexOf(':') >= 0
				&& (File.separatorChar != '\\' || !path.matches("[A-Za-z]:/[^:]+"))) {
			throw new IOException("지원하지 않는 JAR 경로");
		}
		Path input = Paths.get(path);
		boolean parent = !input.isAbsolute();
		for (Path part : input) {
			if (Safe.Skip(part)) {
				throw new IOException("보호 경로");
			}
			// ../shared/a.jar는 허용하되 경로 중간에서 상위 폴더로 우회하지 않음
			if (part.toString().equals("..")) {
				if (!parent) {
					throw new IOException("JAR 경로 순회 확인 필요");
				}
			} else if (!part.toString().equals(".")) {
				parent = false;
			}
		}
		if (!path.startsWith("/")) {
			return root.resolve(input).normalize();
		}
		// /프로젝트명/lib/a.jar 형태는 현재 프로젝트와 같은 상위 폴더의 Eclipse 프로젝트도 확인
		Path workspace = root.getParent();
		Path relative = Paths.get(path.substring(1));
		if (relative.startsWith("..") || !relative.normalize().equals(relative)) {
			throw new IOException("워크스페이스 경로 확인 필요");
		}
		if (workspace != null && relative.getNameCount() > 1) {
			Path sibling = workspace.resolve(relative.getName(0));
			if (sibling.equals(root) || Files.isRegularFile(sibling.resolve(".project"), LinkOption.NOFOLLOW_LINKS)
					|| Files.isRegularFile(sibling.resolve("build.xml"), LinkOption.NOFOLLOW_LINKS)) {
				Path jar = workspace.resolve(relative);
				if (input.isAbsolute() && !jar.equals(input) && Files.exists(input, LinkOption.NOFOLLOW_LINKS)) {
					throw new IOException("워크스페이스와 절대 경로 중복");
				}
				return jar;
			}
		}
		if (!input.isAbsolute()) {
			throw new IOException("워크스페이스 프로젝트 확인 필요");
		}
		return input;
	}

	private static void Validate(Path file) throws IOException {
		for (Path layer = file; layer.getFileName() != null; layer = layer.getParent()) {
			if (Safe.Skip(layer) || Files.isSymbolicLink(layer)) {
				throw new IOException("보호 경로 또는 심볼릭 링크  " + file);
			}
		}
		if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(file)) {
			throw new IOException("JAR 누락 또는 읽기 불가  " + file);
		}
		if (!file.equals(file.toRealPath()) || Files.size(file) > 512L * Safe.MB) {
			throw new IOException("JAR 실제 경로 또는 크기 확인 필요  " + file);
		}
	}

	// 프로세서와 일반 라이브러리는 복사 계획만 공유하고 컴파일 경로는 별도로 유지
	String Add(Project p, Path source, boolean processor) throws IOException {
		Validate(source);
		boolean external = !source.startsWith(p.root);
		String name = Safe.Relative(external ? "lib/" + source.getFileName() : p.root.relativize(source).toString());
		Path target = Safe.Local(p.root, name);
		if (target.startsWith(p.root.resolve(p.classes)) || name.equalsIgnoreCase(p.jar)
				|| target.startsWith(p.root.resolve("build-gradle")) || target.startsWith(p.root.resolve(".settings"))
				|| p.antFiles.contains(name)) {
			throw new IOException("빌드 출력 또는 Ant 설정과 경로 중복  " + name);
		}
		String action = "프로젝트 내부";
		if (external) {
			if (originals.containsKey(source)) {
				return originals.get(source);
			}
			Path lib = target.getParent();
			if (!lib.equals(p.root.resolve("lib")) || Files.exists(lib) && !Files.isDirectory(lib, LinkOption.NOFOLLOW_LINKS)) {
				throw new IOException("lib 경로 확인 필요");
			}
			for (String previous : hashes.keySet()) {
				if (!previous.equals(name) && previous.equalsIgnoreCase(name)) {
					throw new IOException("JAR 이름 대소문자 충돌  " + name);
				}
			}
			String hash = Safe.Hash(source);
			if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
				if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) || !hash.equals(Safe.Hash(target))) {
					throw new IOException("기존 JAR과 이름 충돌  " + name);
				}
				action = "기존 JAR 재사용";
			} else if (hashes.containsKey(name)) {
				if (!hash.equals(hashes.get(name))) {
					throw new IOException("외부 JAR 이름 충돌  " + name);
				}
				action = "동일 JAR 재사용";
			} else {
				copies.put(name, source);
				action = "외부 JAR 복사";
			}
			originals.put(source, name);
			hashes.put(name, hash);
		}
		if (processor) {
			return name;
		}
		antOnly.remove(name);
		if (p.classpath.add(name)) {
			added.add(name);
		}
		details.add(action + "  " + source + "\n    → " + name + (added.contains(name) ? "  [추가]" : "  [Ant 공통]"));
		return name;
	}

	// 외부 JAR은 프로젝트 자체의 스냅샷에 포함되지 않아 원본 위치와 해시를 별도로 확인
	void Check() throws IOException {
		for (Map.Entry<Path, String> entry : originals.entrySet()) {
			Safe.Check();
			Validate(entry.getKey());
			if (!hashes.get(entry.getValue()).equals(Safe.Hash(entry.getKey()))) {
				throw new IOException("분석 후 외부 JAR 변경. 재분석 필요  " + entry.getKey());
			}
		}
	}

	void Copy(String name, Path target) throws IOException {
		Path from = copies.get(name);
		Validate(from);
		// 원본의 읽기 전용 속성은 가져오지 않아야 Windows에서도 실패·취소 시 복사본을 지울 수 있음
		try (InputStream in = Files.newInputStream(from, LinkOption.NOFOLLOW_LINKS);
				OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
			byte[] buffer = new byte[65536];
			long total = 0;
			int n;
			while ((n = in.read(buffer)) != -1) {
				Safe.Check();
				if ((total += n) > 512L * Safe.MB) {
					throw new IOException("JAR 크기 제한 초과  " + name);
				}
				out.write(buffer, 0, n);
			}
		}
		if (!hashes.get(name).equals(Safe.Hash(target))) {
			throw new IOException("외부 JAR 복사본 확인 실패  " + name);
		}
	}

	void Prepare(Project p, Path work) throws IOException {
		if (copies.isEmpty()) {
			return;
		}
		if (!p.Approved() || !work.equals(work.toRealPath()) || work.startsWith(p.root) || p.root.startsWith(work)) {
			throw new IOException("승인한 빌드 사본에서만 Eclipse JAR 추가 가능");
		}
		Files.createDirectories(Safe.Local(work, "lib"));
		for (String name : copies.keySet()) {
			Safe.Check();
			Copy(name, Safe.Local(work, name));
		}
	}

	// lib에 복사한 JAR을 기존 fileset이 중복 포함하거나 순서를 바꾸지 않도록 분석한 순서대로 지정
	void Configure(Project p, Element javac) throws IOException {
		if (!NeedsApproval() && p.factory.jars.isEmpty()) {
			return;
		}
		if (!p.Approved()) {
			throw new IOException("Eclipse JAR 사용 미승인");
		}
		javac.removeAttribute("classpath");
		javac.removeAttribute("classpathref");
		for (Element child : Safe.Children(javac)) {
			if (child.getTagName().equals("classpath")) {
				javac.removeChild(child);
			}
		}
		Element classpath = javac.getOwnerDocument().createElement("classpath");
		for (String name : p.classpath) {
			Element item = javac.getOwnerDocument().createElement("pathelement");
			item.setAttribute("location", name);
			classpath.appendChild(item);
		}
		javac.appendChild(classpath);
	}
}
