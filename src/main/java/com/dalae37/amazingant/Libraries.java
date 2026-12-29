package com.dalae37.amazingant;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import org.w3c.dom.Element;

final class Libraries {
	private static final Pattern VERSION = Pattern.compile("^(.+?)[-_](\\d[\\w.\\-+]*)$");

	static final class Library {
		final String path;
		long size;
		String hash = "", group = "", artifact = "", version = "", evidence = "", status = "정상";
		String manifest = "", classPath;
		final Map<String, Set<String>> services = new LinkedHashMap<>();
		boolean used, processor;
		Library(String path) {
			this.path = path;
		}

		String Key() {
			return group + ":" + artifact;
		}

		public String toString() {
			return path + (used ? " [클래스패스]" : "") + (processor ? " [프로세서 경로]" : "") + "  " + size + " bytes  " + status
					+ "\n" + Key() + ":" + version + "  " + evidence + "\nSHA-256  " + hash + "\n" + manifest;
		}
	}

	private static String Child(Element parent, String name) {
		for (Element child : Safe.Children(parent)) {
			if (child.getTagName().equals(name)) {
				return child.getTextContent().trim();
			}
		}
		return "";
	}

	private static void Metadata(Library lib, Archive jar) throws IOException {
		lib.manifest = jar.manifest.toString() + " " + jar.tools;
		String file = Paths.get(lib.path).getFileName().toString();
		String base = file.substring(0, file.length() - 4);
		Matcher matcher = VERSION.matcher(base);
		String artifact = base, version = "";
		if (matcher.matches()) {
			artifact = matcher.group(1);
			version = matcher.group(2);
		}
		int best = 0;
		for (Map.Entry<String, byte[]> item : jar.metadata.entrySet()) {
			String group, id, v;
			boolean props = item.getKey().endsWith(".properties");
			if (props) {
				Properties p = new Properties();
				p.load(new ByteArrayInputStream(item.getValue()));
				group = p.getProperty("groupId", "");
				id = p.getProperty("artifactId", "");
				v = p.getProperty("version", "");
			} else {
				Element pom = Safe.Xml(item.getValue());
				group = Child(pom, "groupId");
				id = Child(pom, "artifactId");
				v = Child(pom, "version");
				for (Element child : Safe.Children(pom)) {
					if (child.getTagName().equals("parent")) {
						if (group.isEmpty()) {
							group = Child(child, "groupId");
						}
						if (v.isEmpty()) {
							v = Child(child, "version");
						}
					}
				}
			}
			if (id.isEmpty() || id.contains("${")) {
				continue;
			}
			// 하나의 JAR에 여러 라이브러리 정보가 있으면 파일명과 일치하는 artifactId를 우선 사용
			int score = (id.equals(artifact) ? 8 : 0) + (props ? 2 : 1);
			if (score > best && (jar.metadata.size() <= 2 || id.equals(artifact))) {
				best = score;
				lib.group = group.contains("${") ? "" : group;
				lib.artifact = id;
				lib.version = v.contains("${") ? "" : v;
				lib.evidence = item.getKey();
			}
		}
		if (lib.artifact.isEmpty()) {
			String title = jar.manifest.get("implementation-title");
			lib.artifact = title == null ? artifact : title;
			lib.evidence = title == null ? "artifactId 파일명 추정" : "MANIFEST.MF Implementation-Title";
		}
		if (lib.version.isEmpty()) {
			String v = jar.manifest.getOrDefault("implementation-version", jar.manifest.get("bundle-version"));
			lib.version = v == null ? version : v;
			lib.evidence += v != null ? " / MANIFEST.MF 버전" : version.isEmpty() ? " / 버전 미확인" : " / 버전 파일명 추정";
		}
	}

	// 분석 중에는 확장 클래스를 로딩하지 않고 파일과 서비스 등록 정보만 확인
	static Library Read(Project p, String name) throws IOException {
		Library info = new Library(name);
		Path path = p.eclipse.copies.getOrDefault(name, Safe.Local(p.root, name));
		if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
			info.status = "누락";
			return info;
		}
		try {
			info.size = Files.size(path);
			Archive jar = Archive.Read(path, true);
			if (!jar.hash.equals(p.eclipse.hashes.getOrDefault(name, jar.hash))) {
				throw new IOException("분석 도중 외부 JAR 변경");
			}
			info.hash = jar.hash;
			info.classPath = jar.manifest.get("class-path");
			info.services.putAll(jar.services);
			Metadata(info, jar);
		} catch (IOException | IllegalArgumentException e) {
			info.status = "손상 또는 메타데이터 오류 " + Safe.Error(e);
		}
		return info;
	}

	static void Scan(Project project) throws IOException {
		// 실제 입력부터 재귀적으로 분석. lib의 나머지 JAR은 목록과 충돌 검사에만 사용
		Map<String, Library> jars = new LinkedHashMap<>();
		project.dependencies.Scan(project, jars);
		Path lib = Safe.Local(project.root, "lib");
		if (Files.isDirectory(lib)) {
			List<Path> files = Safe.Paths(lib, null);
			Collections.sort(files);
			for (Path path : files) {
				Safe.Check();
				if (path.toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
					String name = project.root.relativize(path).toString().replace(File.separatorChar, '/');
					if (!jars.containsKey(name)) {
						jars.put(name, Read(project, name));
					}
				}
			}
		}
		for (Library info : jars.values()) {
			info.used = project.classpath.contains(info.path);
			info.processor = project.factory.jars.contains(info.path);
			project.libraries.add(info);
		}
	}

	// 프로젝트별 중복은 파일 내용으로 확인하고 프로젝트 간 버전 차이는 groupId와 artifactId 기준으로 확인
	static void Conflicts(List<Project> projects) {
		Map<String, Set<String>> versions = new HashMap<>(), hashes = new HashMap<>();
		Map<String, Set<Path>> owners = new HashMap<>();
		Map<Path, Project> roots = new HashMap<>();
		for (Project project : projects) {
			roots.put(project.root, project);
			project.sharedJars.clear();
		}
		for (Project project : projects) {
			// 다른 프로젝트가 참조하는 원본 JAR은 사용자가 그 프로젝트를 선택하지 않아도 유지
			for (Path jar : project.eclipse.Originals()) {
				for (Path dir = jar.getParent(); dir != null; dir = dir.getParent()) {
					Project owner = roots.get(dir);
					if (owner != null) {
						owner.sharedJars.add(jar);
					}
				}
			}
			for (Library lib : project.libraries) {
				if (lib.hash.isEmpty()) {
					continue;
				}
				versions.computeIfAbsent(lib.Key(), k -> new TreeSet<>()).add(lib.version);
				hashes.computeIfAbsent(lib.Key() + ":" + lib.version, k -> new HashSet<>()).add(lib.hash);
				owners.computeIfAbsent(lib.Key(), k -> new HashSet<>()).add(project.root);
			}
		}
		for (Project project : projects) {
			project.conflicts.clear();
			Map<String, String> seen = new HashMap<>();
			for (Library lib : project.libraries) {
				if (!lib.status.equals("정상")) {
					project.conflicts.add(lib.path + " " + lib.status);
					continue;
				}
				String previous = seen.put(lib.hash, lib.path);
				if (previous != null) {
					project.conflicts.add("중복 JAR " + previous + " / " + lib.path);
				}
				String prefix = owners.get(lib.Key()).size() > 1 ? "프로젝트 간 " : "";
				if (versions.get(lib.Key()).size() > 1) {
					project.conflicts.add(prefix + "버전 차이 " + lib.Key() + " " + versions.get(lib.Key()));
				}
				if (hashes.get(lib.Key() + ":" + lib.version).size() > 1) {
					project.conflicts.add(prefix + "동일 버전 내용 충돌 " + lib.path);
				}
			}
		}
	}
}
