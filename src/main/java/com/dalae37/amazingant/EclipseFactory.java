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
	private final Set<Path> excluded = new HashSet<>();
	boolean batch, implicit, disabled, suppress;

	String Summary() {
		if (jars.isEmpty()) {
			return String.join("\n", details);
		}
		return String.join("\n", details) + "\n컴파일러 확장 경로  " + jars;
	}

	void Providers(String name, String service, Set<String> classes, String hash) {
		String type = service.equals(Archive.PROCESSOR) ? "어노테이션 프로세서"
				: service.equals(Archive.PLUGIN) ? "javac 플러그인" : "이전 APT 서비스 (등록 정보 유지)";
		details.add(type + "  " + name + "  " + classes + "\nSHA-256  " + hash);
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

	boolean Excluded(Project p, String name) throws IOException {
		return disabled || excluded.contains(p.eclipse.Original(p, name)) || excluded.contains(Safe.Local(p.root, name));
	}

	void ImplicitOptions(Project p) throws IOException {
		Properties apt = Settings(p, "org.eclipse.jdt.apt.core.prefs");
		Properties java = Settings(p, "org.eclipse.jdt.core.prefs");
		disabled = !Enabled(apt.getProperty(APT + "aptEnabled", "true"))
				|| !Enabled(java.getProperty("org.eclipse.jdt.core.compiler.processAnnotations", "enabled"));
		if (!disabled && !p.args.contains("-proc:none") && args.isEmpty()) {
			Options(apt);
		}
	}

	void Scan(Project p) throws IOException {
		Path file = Safe.Local(p.root, ".factorypath");
		if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
			return;
		}
		details.add("Eclipse .factorypath");
		String location = ".factorypath";
		String fix = "최상위 요소가 <factorypath>인 XML인지 확인하고 DOCTYPE과 외부 엔티티는 제외하세요.";
		try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
			Element root = Safe.Xml(Safe.Read(in, 2 * Safe.MB));
			if (!root.getTagName().equals("factorypath")) {
				throw new IOException("XML 형식 확인 필요");
			}
			location = ".settings/org.eclipse.jdt.apt.core.prefs";
			fix = "Eclipse 프로젝트 속성의 Java Compiler → Annotation Processing에서 어노테이션 처리 사용 여부를 확인하세요.";
			Properties apt = Settings(p, "org.eclipse.jdt.apt.core.prefs");
			location = ".settings/org.eclipse.jdt.core.prefs";
			Properties java = Settings(p, "org.eclipse.jdt.core.prefs");
			location = ".settings  ·  org.eclipse.jdt.apt.core.prefs의 aptEnabled 및 org.eclipse.jdt.core.prefs의 processAnnotations";
			if (!Enabled(apt.getProperty(APT + "aptEnabled", "true"))
					|| !Enabled(java.getProperty("org.eclipse.jdt.core.compiler.processAnnotations", "enabled"))) {
				this.disabled = true;
				details.add("어노테이션 처리 사용 안 함");
				return;
			}
			int disabled = 0, index = 0;
			for (Element entry : Safe.Children(root)) {
				Safe.Check();
				location = ".factorypath  ·  " + entry.getTagName() + " " + (++index) + "  "
						+ EclipseClasspath.Attribute(entry, "kind") + "  " + EclipseClasspath.Attribute(entry, "id");
				fix = "factorypathentry의 kind와 id를 확인하고 enabled를 true 또는 false로 지정하세요.";
				if (!entry.getTagName().equals("factorypathentry") || !Safe.Children(entry).isEmpty()) {
					throw new IOException("프로세서 항목 확인 필요");
				}
				String kind = entry.getAttribute("kind"), id = entry.getAttribute("id").replace('\\', '/');
				if (!Enabled(entry.getAttribute("enabled"))) {
					disabled++;
					// 비활성 항목은 파일을 열거나 복사하지 않고 일반 클래스패스에서 재등록되는 경우만 방지
					try {
						if (kind.equals("EXTJAR")) {
							excluded.add(EclipseClasspath.Resolve(p.root, id));
						} else if (kind.equals("WKSPJAR")) {
							excluded.add(Workspace(p, id));
						}
					} catch (IOException | IllegalArgumentException ignored) {
						// 현재 프로젝트에서 해석할 수 없는 비활성 항목
					}
					continue;
				}
				Path source;
				fix = "Eclipse의 Java Compiler → Annotation Processing → Factory Path에서 신뢰하는 프로세서 JAR을 지정하세요."
						+ " 외부 파일은 EXTJAR, 워크스페이스 파일은 WKSPJAR로 등록하세요.";
				if (kind.equals("EXTJAR")) {
					source = EclipseClasspath.Resolve(p.root, id);
				} else if (kind.equals("WKSPJAR")) {
					fix = "id를 /프로젝트명/lib/파일명.jar 형식으로 지정하고 해당 프로젝트와 JAR이 같은 워크스페이스에 있는지 확인하세요.";
					source = Workspace(p, id);
				} else {
					throw new IOException("지원하지 않는 프로세서 종류  " + kind);
				}
				fix = "runInBatchMode를 true 또는 false로 지정하세요.";
				if (entry.hasAttribute("runInBatchMode") && Enabled(entry.getAttribute("runInBatchMode"))) {
					batch = true;
				}
				fix = "프로세서 JAR을 복구하거나 id를 읽을 수 있는 파일 경로로 수정하세요. lib에 복사할 때 같은 이름의 파일과 충돌하지 않아야 합니다.";
				String name = p.eclipse.Add(p, source, true);
				p.libraryLocations.putIfAbsent(name, location);
				jars.add(name);
				details.add("프로세서 경로  " + source + "\n    → " + name);
			}
			if (disabled > 0) {
				details.add("사용 안 함  " + disabled + "개");
			}
			if (!jars.isEmpty()) {
				if (p.args.contains("-proc:none")) {
					location = ".factorypath  ·  Ant javac의 -proc:none";
					fix = "프로세서가 필요하면 Ant의 -proc:none 옵션을 제거하고, 사용하지 않으면 .factorypath에서 해당 항목의 enabled를 false로 설정하세요.";
					throw new IOException("Ant -proc:none과 프로세서 설정 충돌");
				}
				location = ".settings/org.eclipse.jdt.apt.core.prefs  ·  " + APT + "processorOptions";
				fix = "동일한 옵션을 중복 지정하지 말고 경로나 민감정보가 포함된 옵션은 제외하세요.";
				Options(apt);
				if (batch) {
					details.add("전체 컴파일");
				}
			}
		} catch (IOException | IllegalArgumentException e) {
			details.add(p.Issue(true, location, Safe.Error(e), fix));
		}
	}

	// 승인한 프로세서만 임시 Ant 빌드에 사용하고 생성된 소스는 JAR 입력과 분리
	void Configure(Project p, Element javac, Path work) throws IOException {
		if (suppress && !p.args.contains("-proc:none")) {
			Element arg = javac.getOwnerDocument().createElement("compilerarg");
			arg.setAttribute("value", "-proc:none");
			javac.appendChild(arg);
		}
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
