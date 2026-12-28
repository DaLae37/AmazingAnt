package com.dalae37.amazingant;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.Stream;
import org.w3c.dom.Element;

final class Libraries {
	private static final Pattern VERSION = Pattern.compile("^(.+?)[-_](\\d[\\w.\\-+]*)$");

	static final class Library {
		final String path;
		long size;
		String hash = "", group = "", artifact = "", version = "", evidence = "", status = "정상";
		String manifest = "";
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

	static void Scan(Project project) throws IOException {
		// lib 전체를 분석하되 Ant와 Eclipse에서 참조한 JAR만 Gradle 의존성으로 사용
		Set<String> jars = new LinkedHashSet<>(project.classpath);
		jars.addAll(project.factory.jars);
		Set<String> processors = new LinkedHashSet<>(), classes = new HashSet<>();
		Path lib = Safe.Local(project.root, "lib");
		if (Files.isDirectory(lib)) {
			try (Stream<Path> paths = Files.walk(lib)) {
				paths.filter(p -> p.toString().toLowerCase(Locale.ROOT).endsWith(".jar")).sorted()
						.forEach(p -> jars.add(project.root.relativize(p).toString().replace('\\', '/')));
			}
		}
		for (String name : jars) {
			Safe.Check();
			Library info = new Library(name);
			info.used = project.classpath.contains(name);
			info.processor = project.factory.jars.contains(name);
			project.libraries.add(info);
			Path path = project.eclipse.copies.getOrDefault(name, Safe.Local(project.root, name));
			if (!Files.isRegularFile(path)) {
				info.status = "누락";
			} else {
				try {
					info.size = Files.size(path);
					Archive jar = Archive.Read(path, true);
					if (!jar.hash.equals(project.eclipse.hashes.getOrDefault(name, jar.hash))) {
						throw new IOException("분석 도중 외부 JAR 변경");
					}
					info.hash = jar.hash;
					Metadata(info, jar);
					boolean service = jar.files.containsKey(Archive.PROCESSOR);
					if (info.processor) {
						processors.addAll(jar.processors);
						for (String pathName : jar.files.keySet()) {
							if (pathName.endsWith(".class")) {
								classes.add(pathName);
							}
						}
						if (!jar.processors.isEmpty()) {
							project.factory.Providers(name, jar.processors);
						}
					}
					if ((info.used || info.processor) && (service && !info.processor
							|| jar.files.containsKey("META-INF/services/com.sun.source.util.Plugin")
							|| jar.files.containsKey("META-INF/services/com.sun.mirror.apt.AnnotationProcessorFactory")
							|| jar.manifest.containsKey("class-path"))) {
						project.review.add("암시적 의존성 또는 컴파일러 확장 확인 필요 " + name);
					}
				} catch (IOException | IllegalArgumentException e) {
					info.status = "손상 또는 메타데이터 오류 " + Safe.Error(e);
				}
			}
			if (!"정상".equals(info.status) && (info.used || info.processor)) {
				project.review.add(name + " " + info.status);
			}
		}
		if (!project.factory.jars.isEmpty() && (processors.isEmpty()
				|| processors.stream().anyMatch(name -> !classes.contains(name.replace('.', '/') + ".class")))) {
			project.review.add(".factorypath  표준 어노테이션 프로세서 등록 확인 필요");
		}
	}

	// 프로젝트별 중복은 파일 내용으로 확인하고 프로젝트 간 버전 차이는 groupId와 artifactId 기준으로 확인
	static void Conflicts(List<Project> projects) {
		Map<String, Set<String>> versions = new HashMap<>(), hashes = new HashMap<>();
		Map<String, Set<Path>> owners = new HashMap<>();
		for (Project project : projects) {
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
