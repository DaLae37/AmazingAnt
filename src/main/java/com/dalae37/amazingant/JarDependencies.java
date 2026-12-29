package com.dalae37.amazingant;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

final class JarDependencies {
	final Set<String> added = new LinkedHashSet<>();
	private final Set<String> details = new LinkedHashSet<>();
	private final Map<String, List<String>> links = new LinkedHashMap<>();
	private final Map<String, List<Project.Guidance>> missingJars = new LinkedHashMap<>();
	boolean changed;
	private int references;

	String Summary() {
		return details.isEmpty() ? "" : "JAR Manifest Class-Path\n" + String.join("\n", details);
	}

	void Scan(Project p, Map<String, Libraries.Library> jars) throws IOException {
		Set<String> direct = new LinkedHashSet<>(p.classpath);
		ResolveAll(p, jars);
		if (p.junit.present) {
			int before = p.classpath.size();
			p.junit.Scan(p);
			if (before != p.classpath.size()) {
				direct.addAll(p.eclipse.added);
				ResolveAll(p, jars);
			}
		}
		// 프로세서 전용 경로는 별도로 승인. 일반 클래스패스의 간접 참조도 복사 수에 포함
		p.eclipse.libraryCopies = (int)p.eclipse.copies.keySet().stream().filter(p.classpath::contains).count();
		for (List<Project.Guidance> messages : missingJars.values()) {
			for (Project.Guidance item : messages) {
				details.add(p.Issue(false, item));
			}
		}
		added.addAll(p.classpath);
		added.removeAll(direct);
		changed = !new ArrayList<>(direct).equals(new ArrayList<>(p.classpath));
		boolean declared = !p.factory.jars.isEmpty();
		if (p.classpath.stream().anyMatch(name -> !jars.get(name).services.isEmpty())) {
			p.factory.ImplicitOptions(p);
		}
		// 프로세서와 플러그인은 클래스패스에서 발견해도 별도 승인을 거쳐야 함
		for (String name : p.classpath) {
			Libraries.Library info = jars.get(name);
			if (info.services.isEmpty() || p.factory.jars.contains(name)) {
				continue;
			}
			if (!info.services.containsKey(Archive.PLUGIN) && (p.args.contains("-proc:none") || p.factory.Excluded(p, name))) {
				p.factory.suppress = true;
				p.notes.add("어노테이션 처리 사용 안 함  " + name);
				continue;
			}
			p.factory.implicit = true;
			p.factory.jars.add(name);
		}
		if (p.factory.implicit && !declared) {
			// -processorpath를 지정하기 전 javac는 일반 클래스패스의 보조 JAR도 함께 사용함
			Set<String> path = new LinkedHashSet<>();
			for (String name : p.classpath) {
				Libraries.Library info = jars.get(name);
				if (p.factory.jars.contains(name) || info.services.isEmpty() && info.status.equals("정상")) {
					path.add(name);
				}
			}
			p.factory.jars.clear();
			p.factory.jars.addAll(path);
		}
		if (!p.factory.jars.isEmpty()) {
			// 명시한 확장 경로가 있으면 javac는 일반 클래스패스에서 프로세서를 검색하지 않음
			p.factory.suppress = p.factory.disabled;
			Expand(p, p.factory.jars, jars);
			Extensions(p, jars, declared);
		} else {
			p.factory.args.clear();
		}
	}

	// Ant에서 누락된 JAR이 다른 외부 JAR의 하위 참조로 복사될 수 있음.
	// 최종 복사 계획으로 다시 읽은 후에만 확장 서비스 및 승인 대상을 확정
	private void ResolveAll(Project p, Map<String, Libraries.Library> jars) throws IOException {
		for (int pass = 0; pass < 4; pass++) {
			Expand(p, p.classpath, jars);
			Expand(p, p.factory.jars, jars);
			if (Collections.disjoint(missingJars.keySet(), p.eclipse.copies.keySet())) {
				return;
			}
			missingJars.clear();
			links.clear();
			details.clear();
			jars.clear();
		}
		throw new IOException("Class-Path 복사 경로가 반복해서 변경됩니다. 동일한 이름의 JAR을 확인하세요.");
	}

	// 참조하는 JAR 바로 다음에 의존성을 배치. 클래스패스와 프로세서 경로는 따로 순환 검사
	private void Expand(Project p, Set<String> paths, Map<String, Libraries.Library> jars) throws IOException {
		Set<String> ordered = new LinkedHashSet<>();
		for (String name : paths) {
			Visit(p, name, ordered, jars, 0);
		}
		paths.clear();
		paths.addAll(ordered);
	}

	private void Visit(Project p, String name, Set<String> ordered, Map<String, Libraries.Library> jars, int depth) throws IOException {
		Safe.Check();
		if (!ordered.add(name)) {
			return;
		}
		if (depth > 128 || ordered.size() > 10000) {
			throw new IOException("JAR Class-Path 참조 한도 초과  " + name + "  → 중복 경로 및 참조 단계를 확인하세요.");
		}
		List<String> children = links.get(name);
		if (children == null) {
			children = new ArrayList<>();
			links.put(name, children);
			Libraries.Library info = Libraries.Read(p, name);
			jars.put(name, info);
			if (!info.status.equals("정상")) {
				if (info.status.equals("누락") && !p.factory.jars.contains(name)) {
					String file = p.compileFile == null ? "build.xml" : p.compileFile;
					missingJars.computeIfAbsent(name, k -> new ArrayList<>()).add(new Project.Guidance(
							file + "  ·  javac classpath  ·  " + name, "JAR 누락. Gradle에도 이 경로가 남습니다.",
							"사용하는 JAR이면 위 경로에 복원하거나 Ant의 classpath 또는 path에서 실제 JAR 위치를 지정하세요."));
				} else {
					p.Issue(true, p.libraryLocations.getOrDefault(name, name), info.status, "파일을 읽을 수 있는지 확인하세요. 손상되었다면 같은 버전의 정상 JAR로 교체하세요.");
				}
				return;
			}
			if (info.classPath != null) {
				if (info.classPath.trim().isEmpty()) {
					details.add(name + "  ·  빈 Class-Path");
				} else {
					StringTokenizer tokens = new StringTokenizer(info.classPath);
					while (tokens.hasMoreTokens()) {
						Safe.Check();
						if (++references > 20000) {
							throw new IOException("JAR Class-Path 참조 개수 초과  " + name);
						}
						String token = tokens.nextToken();
						try {
							String target = Resolve(p, name, token);
							if (target != null) {
								children.add(target);
								details.add(name + "  →  " + target);
							}
						} catch (IOException | IllegalArgumentException e) {
							String value = token.matches(".*[:?#@].*") ? "외부 주소 또는 잘못된 참조" : Safe.Redact(token);
							p.Issue(true, name + "  ·  META-INF/MANIFEST.MF  ·  Class-Path  ·  " + value, Safe.Error(e),
									"이 JAR을 만든 프로젝트에서 Class-Path를 로컬 JAR의 상대 경로로 수정해 다시 빌드하거나 올바른 배포본으로 교체하세요.");
						}
					}
				}
			}
		}
		for (String child : children) {
			Visit(p, child, ordered, jars, depth + 1);
		}
	}

	// 네트워크 접근 없이 선언한 JAR의 원래 위치와 적용 후 위치 양쪽에서 동일한 상대 경로로 해석
	private String Resolve(Project p, String owner, String token) throws IOException {
		URI uri;
		try {
			uri = new URI(token);
		} catch (URISyntaxException e) {
			throw new IOException("잘못된 JAR 주소");
		}
		String path = uri.getPath();
		if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
				|| path == null || path.length() > 4096 || path.isEmpty() || path.startsWith("/")
				|| path.matches("(?s).*[\\\\:;?*$\\p{Cntrl}].*") || token.toLowerCase(Locale.ROOT).matches(".*%(2f|2e|5c).*")) {
			throw new IOException("외부 주소 또는 지원하지 않는 경로");
		}
		Path from = p.eclipse.Original(p, owner), source = from.getParent();
		Path target = Safe.Local(p.root, owner).getParent();
		boolean external = !from.startsWith(p.root);
		Path base = external ? p.root.resolve("lib") : p.root;
		for (String part : path.split("/")) {
			if (part.isEmpty() || part.equals(".")) {
				continue;
			}
			if (part.equals("..")) {
				if (target.equals(base) || source.getParent() == null || !token.contains("..")) {
					throw new IOException("상위 폴더 범위 초과");
				}
				target = target.getParent();
				source = source.getParent();
			} else {
				String relative = Safe.Relative(part);
				target = target.resolve(relative);
				source = source.resolve(relative);
				if (Safe.Skip(target) || Files.isSymbolicLink(source) || Files.isSymbolicLink(target)) {
					throw new IOException("보호 경로 또는 심볼릭 링크");
				}
			}
		}
		if (!target.startsWith(base) || !external && !source.equals(target)) {
			throw new IOException("프로젝트 밖의 경로");
		}
		if (path.equals(".") || path.equals("./")) {
			if (Files.exists(source.resolve("META-INF/services"), LinkOption.NOFOLLOW_LINKS)
					|| Files.exists(target.resolve("META-INF/services"), LinkOption.NOFOLLOW_LINKS)) {
				throw new IOException("폴더에 등록된 컴파일러 서비스 확인 필요");
			}
			details.add(owner + "  →  현재 JAR 폴더 유지");
			return null;
		}
		if (!path.toLowerCase(Locale.ROOT).endsWith(".jar")) {
			throw new IOException("JAR 이외의 경로");
		}
		String name = Safe.Relative(p.root.relativize(target).toString());
		if (Files.notExists(source, LinkOption.NOFOLLOW_LINKS)) {
			if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) || p.eclipse.copies.containsKey(name)) {
				details.add(owner + "  →  " + name + "  (프로젝트 경로에서 확인)");
				return name;
			}
			String expected = external ? source.toString() : name;
			missingJars.computeIfAbsent(name, k -> new ArrayList<>()).add(new Project.Guidance(
					owner + "  ·  META-INF/MANIFEST.MF  ·  Class-Path  ·  " + token,
					"참조한 JAR 누락  " + expected, "이 의존성을 사용한다면 위 누락 경로에 JAR을 복원하세요. 상대 경로는 참조한 JAR의 폴더 기준입니다."));
			return null;
		}
		p.eclipse.Track(p, source, name);
		if (source.equals(p.eclipse.copies.get(name))) {
			details.add("외부 JAR 복사  " + source + "\n    → " + name);
		}
		return name;
	}

	private void Extensions(Project p, Map<String, Libraries.Library> jars, boolean declared) throws IOException {
		Set<String> missing = new LinkedHashSet<>();
		boolean processor = false;
		for (String name : p.factory.jars) {
			Libraries.Library info = jars.get(name);
			if (info == null) {
				continue;
			}
			for (Map.Entry<String, Set<String>> entry : info.services.entrySet()) {
				if (entry.getKey().equals(Archive.PROCESSOR) && p.factory.Excluded(p, name) && !p.factory.suppress) {
					p.Issue(true, ".factorypath  ·  " + name, "비활성 프로세서가 다른 확장 경로에서도 참조됩니다.",
							"활성 프로세서 JAR의 Class-Path를 확인하고 비활성 프로세서를 불러오지 않는 구성을 사용하세요.");
				}
				processor |= entry.getKey().equals(Archive.PROCESSOR);
				p.factory.Providers(name, entry.getKey(), entry.getValue(), info.hash);
				missing.addAll(entry.getValue());
			}
		}
		if (declared && !processor && !p.factory.implicit) {
			p.Issue(true, ".factorypath  ·  " + p.factory.jars, "표준 어노테이션 프로세서 등록 누락",
					"프로세서 JAR의 " + Archive.PROCESSOR + "에 구현 클래스가 등록된 버전을 지정하세요.");
		}
		// 구현체가 별도 의존 JAR에 들어 있는 경우까지 확인. 제공자 클래스를 분석 중 실행하지 않음
		for (String name : p.factory.jars) {
			Safe.Check();
			if (missing.isEmpty()) {
				break;
			}
			if (!jars.get(name).status.equals("정상")) {
				continue;
			}
			try (ZipFile zip = new ZipFile(p.eclipse.copies.getOrDefault(name, Safe.Local(p.root, name)).toFile())) {
				missing.removeIf(provider -> zip.getEntry(provider.replace('.', '/') + ".class") != null);
			}
		}
		if (!missing.isEmpty()) {
			p.Issue(true, "컴파일러 확장 경로  ·  " + p.factory.jars, "컴파일러 확장 구현 클래스 누락  " + missing,
					"등록된 클래스를 포함한 JAR을 프로세서 경로에 추가하거나 올바른 버전으로 교체하세요.");
		}
	}
}
