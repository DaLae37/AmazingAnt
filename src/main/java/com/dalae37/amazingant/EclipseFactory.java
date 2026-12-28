package com.dalae37.amazingant;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.w3c.dom.Element;

final class EclipseFactory {
	private static final String APT = "org.eclipse.jdt.apt.";
	final Set<String> jars = new LinkedHashSet<>();
	final List<String> args = new ArrayList<>();
	private final List<String> details = new ArrayList<>();
	boolean batch;

	String Summary() {
		return String.join("\n", details);
	}

	void Providers(String name, Set<String> processors) {
		details.add(name + "  " + processors);
	}

	private static Properties Settings(Project p, String file) throws IOException {
		Path path = Safe.Local(p.root, ".settings/" + file);
		Properties settings = new Properties();
		if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
			try (InputStream in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
				settings.load(new ByteArrayInputStream(Safe.Read(in, 2 * Safe.MB)));
			} catch (IllegalArgumentException e) {
				throw new IOException("Eclipse 프로세서 설정 형식 확인 필요");
			}
		}
		return settings;
	}

	private static boolean Enabled(String text) throws IOException {
		if (text.equalsIgnoreCase("true") || text.equals("enabled")) {
			return true;
		}
		if (text.equalsIgnoreCase("false") || text.equals("disabled")) {
			return false;
		}
		throw new IOException("프로세서 사용 여부 확인 필요");
	}

	// 워크스페이스 경로는 파일 시스템의 절대 경로로 해석하지 않음
	private static Path Workspace(Project p, String id) throws IOException {
		String path = Safe.Relative(id.startsWith("/") ? id.substring(1) : id);
		String[] parts = path.split("/", 2);
		if (parts.length == 2 && path.toLowerCase(Locale.ROOT).endsWith(".jar")) {
			if (EclipseLaunch.Owns(p, parts[0])) {
				return Safe.Local(p.root, parts[1]);
			}
			Path parent = p.root.getParent();
			if (parent != null) {
				Path sibling = Safe.Local(parent, parts[0]);
				if (!sibling.equals(p.root) && (Files.isRegularFile(sibling.resolve(".project"), LinkOption.NOFOLLOW_LINKS)
						|| Files.isRegularFile(sibling.resolve("build.xml"), LinkOption.NOFOLLOW_LINKS))) {
					return Safe.Local(parent, path);
				}
			}
		}
		throw new IOException("워크스페이스 프로세서 경로 확인 필요");
	}

	private void Options(Properties settings) throws IOException {
		String prefix = APT + "processorOptions";
		Set<String> keys = new LinkedHashSet<>();
		for (String property : new TreeSet<>(settings.stringPropertyNames())) {
			if (!property.startsWith(prefix)) {
				continue;
			}
			if (!property.startsWith(prefix + "/") && !property.startsWith(prefix + ".")) {
				throw new IOException("프로세서 옵션 형식 확인 필요");
			}
			String key = property.substring(prefix.length() + 1), value = settings.getProperty(property);
			String pair = key + "=" + value;
			if (key.length() > 256 || !key.matches("[A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)*") || !keys.add(key)
					|| value.length() > 4096 || !Safe.Redact(pair).equals(pair) || pair.matches("(?is).*(passphrase|auth[_-]?key|-----BEGIN ).*")
					|| value.matches("(?s).*[\\p{Cntrl}$@].*") || value.contains("..") || value.contains(":")
					|| value.startsWith("/") || value.contains("\\")) {
				throw new IOException("프로세서 옵션 경로 또는 민감정보 확인 필요");
			}
			args.add("-A" + pair);
		}
		if (!keys.isEmpty()) {
			details.add("프로세서 옵션  " + keys);
		}
	}

	void Scan(Project p) throws IOException {
		Path file = Safe.Local(p.root, ".factorypath");
		if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
			return;
		}
		details.add("Eclipse .factorypath");
		try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
			Element root = Safe.Xml(Safe.Read(in, 2 * Safe.MB));
			if (!root.getTagName().equals("factorypath")) {
				throw new IOException("XML 형식 확인 필요");
			}
			Properties apt = Settings(p, "org.eclipse.jdt.apt.core.prefs");
			Properties java = Settings(p, "org.eclipse.jdt.core.prefs");
			if (!Enabled(apt.getProperty(APT + "aptEnabled", "true"))
					|| !Enabled(java.getProperty("org.eclipse.jdt.core.compiler.processAnnotations", "enabled"))) {
				details.add("어노테이션 처리 사용 안 함");
				return;
			}
			int disabled = 0;
			for (Element entry : Safe.Children(root)) {
				Safe.Check();
				if (!entry.getTagName().equals("factorypathentry") || !Safe.Children(entry).isEmpty()) {
					throw new IOException("프로세서 항목 확인 필요");
				}
				if (!Enabled(entry.getAttribute("enabled"))) {
					disabled++;
					continue;
				}
				String kind = entry.getAttribute("kind"), id = entry.getAttribute("id").replace('\\', '/');
				Path source;
				if (kind.equals("EXTJAR")) {
					source = EclipseClasspath.Resolve(p.root, id);
				} else if (kind.equals("WKSPJAR")) {
					source = Workspace(p, id);
				} else {
					throw new IOException("지원하지 않는 프로세서 종류  " + kind);
				}
				if (entry.hasAttribute("runInBatchMode") && Enabled(entry.getAttribute("runInBatchMode"))) {
					batch = true;
				}
				String name = p.eclipse.Add(p, source, true);
				jars.add(name);
				details.add("프로세서 경로  " + source + "\n    → " + name);
			}
			if (disabled > 0) {
				details.add("사용 안 함  " + disabled + "개");
			}
			if (!jars.isEmpty()) {
				if (p.args.contains("-proc:none")) {
					throw new IOException("Ant -proc:none과 프로세서 설정 충돌");
				}
				Options(apt);
				if (batch) {
					details.add("전체 컴파일");
				}
			}
		} catch (IOException | IllegalArgumentException e) {
			String reason = ".factorypath  " + Safe.Error(e);
			details.add(reason);
			p.review.add(reason);
		}
	}

	// 승인한 프로세서만 임시 Ant 빌드에 사용하고 생성된 소스는 JAR 입력과 분리
	void Configure(Project p, Element javac, Path work) throws IOException {
		if (jars.isEmpty()) {
			return;
		}
		if (!p.factoryApproved) {
			throw new IOException("어노테이션 프로세서 미승인");
		}
		StringJoiner path = new StringJoiner(File.pathSeparator);
		for (String name : jars) {
			path.add(Safe.Local(work, name).toString());
		}
		Path generated = Files.createDirectory(work.resolveSibling("generated-sources"));
		List<String> values = new ArrayList<>(Arrays.asList("-processorpath", path.toString(), "-s", generated.toString()));
		values.addAll(args);
		for (String value : values) {
			Element arg = javac.getOwnerDocument().createElement("compilerarg");
			arg.setAttribute("value", value);
			javac.appendChild(arg);
		}
	}
}
