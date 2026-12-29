package com.dalae37.amazingant;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.tools.ToolProvider;

import static com.dalae37.amazingant.IntegrationChecks.Check;
import static com.dalae37.amazingant.UnitChecks.Write;

final class IdeChecks {
	private static final String IDEA = "demo.iml", NB = "nbproject/project.properties", CODE = ".vscode/settings.json";
	private static final String LIBRARY = ".idea/libraries/main.xml";

	private static void Settings(Path root) throws IOException {
		Write(root.resolve(IDEA), "<module type='JAVA_MODULE'><component name='NewModuleRootManager'>\n"
				+ "<orderEntry type='library' name='main' level='project'/>\n"
				+ "<orderEntry type='library' name='unused' level='project' scope='TEST'/>\n"
				+ "<orderEntry type='module-library'><library><CLASSES><root url='jar://$MODULE_DIR$/extra.jar!/'/></CLASSES>"
				+ "<SOURCES><root url='jar://$MODULE_DIR$/source.jar!/'/></SOURCES></library></orderEntry>\n"
				+ "</component></module>\n");
		Write(root.resolve(LIBRARY), "<component name='libraryTable'><library name='main'><CLASSES>"
				+ "<root url='jar://$PROJECT_DIR$/../shared/idea%20lib.jar!/'/></CLASSES></library></component>");
		Write(root.resolve(".idea/libraries/unused.xml"), "<component name='libraryTable'><library name='unused'>"
				+ "<CLASSES><root url='jar://$PROJECT_DIR$/unused.jar!/'/></CLASSES></library></component>");
		Write(root.resolve(NB), "file.reference.tool=../shared/netbeans.jar\nfile.reference.tests=unused.jar\n"
				+ "javac.classpath=\\\n  ${file.reference.tool}:\\\n  extra.jar\njavac.test.classpath=${file.reference.tests}\n");
		Write(root.resolve(CODE), "{\n// \"java.project.referencedLibraries\": [\"unused.jar\"]\n"
				+ "\"editor.fontSize\": 13, \"settingsSync.ignoredSettings\": [],\n"
				+ "\"java.project.referencedLibraries\": {\"include\": [\"lib/**/*.jar\"],\n"
				+ "\"exclude\": [\"lib/test/**\"], \"sources\": {\"lib/code.jar\":\"lib/code-src.jar\"},},\n}\n");
		UnitChecks.Library(root.resolve("unused.jar"), "1");
		UnitChecks.Library(root.resolve("lib/test/unused.jar"), "1");
		UnitChecks.Library(root.resolve("lib/code-src.jar"), "1");
		UnitChecks.Library(root.resolve("extra.jar"), "1");
	}

	private static void CheckPaths(Project p) {
		Check(p.Analyzed() && p.warnings.isEmpty() && p.eclipse.NeedsApproval() && !p.Approved(), p.Summary());
		Check(p.classpath.equals(new LinkedHashSet<>(Arrays.asList("lib/idea lib.jar", "extra.jar", "lib/netbeans.jar", "lib/code.jar")))
				&& p.eclipse.copies.size() == 2 && !p.script.contains("unused.jar") && !p.script.contains("../shared"), p.Summary());
	}

	static void Run(Path root) throws Exception {
		Path project = root.resolve("test");
		Fixtures.SourceJar(project);
		Settings(project);
		UnitChecks.Library(root.resolve("shared/idea lib.jar"), "1");
		UnitChecks.Library(root.resolve("shared/netbeans.jar"), "1");
		UnitChecks.Library(project.resolve("lib/code.jar"), "1");
		CheckPaths(AntAnalyzer.Analyze(project, ""));

		Path code = project.resolve(CODE);
		Write(code, "{\"java.project.referencedLibraries\":[\"lib/code.jar\", \"extra.jar\"], /* skip */ \"other\":false}");
		CheckPaths(AntAnalyzer.Analyze(project, ""));
		Write(code, "{\"java.project.referencedLibraries\":[\"${HOME}/.bld/dist/bld-{{v version/}}.jar\", \"lib/*.jar\"]}");
		Project mixed = AntAnalyzer.Analyze(project, "");
		Check(mixed.classpath.contains("lib/code.jar") && !mixed.warnings.isEmpty(), mixed.Summary());
		Write(code, "{\"java.project.referencedLibraries\":{\"include\":[\"lib/*.jar\"],\"exclude\":[\"${HOME}/*.jar\"]}}");
		Project excluded = AntAnalyzer.Analyze(project, "");
		Check(!excluded.classpath.contains("lib/code.jar") && !excluded.warnings.isEmpty(), excluded.Summary());
		Write(code, "{\"java.project.referencedLibraries\": [\"unused.jar\"], \"java.project.referencedLibraries\": [\"extra.jar\"]}");
		Write(project.resolve(IDEA), "<!DOCTYPE module><module/>");
		Write(project.resolve(NB), "javac.classpath=${libs.unknown.classpath}\n");
		Write(project.resolve("pom.xml"), "<project/>");
		Write(project.resolve("other.jpr"), "<project/>");
		Project invalid = AntAnalyzer.Analyze(project, "");
		for (String name : Arrays.asList("IntelliJ", "NetBeans", "VS Code", "pom.xml", "other.jpr")) {
			Check(invalid.warnings.stream().anyMatch(line -> line.contains(name)) && invalid.classpath.isEmpty(), invalid.Summary());
		}
		Write(code, "{\"java.project.referencedLibraries\":[\"https://example.invalid/remote.jar\"]}");
		Check(AntAnalyzer.Analyze(project, "").classpath.isEmpty(), "VS Code 원격 참조 제외");
		Write(code, "{\"java.project.referencedLibraries\":[\"missing.jar\"]}");
		Project missing = AntAnalyzer.Analyze(project, "");
		Check(missing.warnings.stream().anyMatch(line -> line.contains("missing.jar")) && missing.classpath.isEmpty(), missing.Summary());
		System.out.println("IDE 라이브러리 참조 및 테스트·소스 제외, 지원하지 않는 설정과 누락 JAR 안내 통과");
	}

	static void Guidance(Path root) throws Exception {
		Fixtures.SourceJar(root);
		Path file = Write(root.resolve(".classpath"), "<classpath><classpathentry kind='lib' path='lib/needed.jar'/>"
				+ "<classpathentry kind='var' path='SHARED/core.jar'/><classpathentry kind='src' path='/common'/>"
				+ "<classpathentry kind='lib' path='https://example.invalid/remote.jar?token=privateValue'/></classpath>");
		Write(root.resolve(NB), "javac.classpath=${libs.unknown.classpath}\n");
		Write(root.resolve(CODE), "{\"java.project.referencedLibraries\":[\"missing.jar\"]}");
		String before = Safe.Snapshot(root, null);
		Project p = AntAnalyzer.Analyze(root, "");
		Check(!p.Analyzed() && p.review.size() == 1 && p.warnings.size() == 5 && p.guidance.size() == 6, p.Summary());
		Check(p.Review().contains("classpathentry 4") && p.Review().contains("조치") && !p.Summary().contains("privateValue"), p.Summary());
		for (String value : Arrays.asList("path=\"lib/needed.jar\"", "SHARED/core.jar", "Classpath Variables", "/common",
				"nbproject/project.properties", "libs.unknown.classpath", "java.project.referencedLibraries", "missing.jar")) {
			Check(p.Warning().contains(value), p.Warning());
		}
		for (String ext : Arrays.asList("csv", "json")) {
			Path report = root.resolveSibling("guidance." + ext);
			Report.Save(report, Collections.singletonList(p));
			String text = new String(Safe.Read(report), java.nio.charset.StandardCharsets.UTF_8);
			Check(text.contains("needed.jar") && text.contains("원인") && text.contains("조치") && !text.contains("privateValue"), ext);
		}
		Check(Safe.Snapshot(root, null).equals(before), "검토 안내 중 원본 유지");
		Write(file, "<classpath><classpathentry kind='lib' path='lib/broken.jar'/></classpath>");
		Write(root.resolve("lib/broken.jar"), "broken");
		Project broken = AntAnalyzer.Analyze(root, "");
		Check(!broken.Analyzed() && broken.Review().contains(".classpath") && broken.Review().contains("lib/broken.jar")
				&& broken.Review().contains("손상"), broken.Review());
		Write(file, "<notClasspath/>");
		Project xml = AntAnalyzer.Analyze(root, "");
		Check(!xml.Analyzed() && xml.Review().contains(".classpath") && xml.Review().contains("<classpathentry>"), xml.Review());
		Files.delete(file);
		Write(root.resolve(".factorypath"), "<factorypath><factorypathentry enabled='true' kind='EXTJAR' id='lib/tool.jar'/></factorypath>");
		Project factory = AntAnalyzer.Analyze(root, "");
		Check(!factory.Analyzed() && factory.Review().contains(".factorypath") && factory.Review().contains("id=\"lib/tool.jar\"")
				&& factory.Review().contains("조치"), factory.Review());
		System.out.println("IDE 설정별 위치·원인·조치, 필수 및 선택 구분, CSV·JSON 민감정보 제외와 원본 유지 통과");
	}

	private static Path Library(Path root, Path target, String name) throws IOException {
		Path source = Write(root.resolve(name + ".java"), "package ide; public class " + name + " {}");
		Check(ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none", "-d", root.toString(), source.toString()) == 0, name);
		String item = "ide/" + name + ".class";
		return UnitChecks.Jar(target, Collections.singletonMap(item, Safe.Read(root.resolve(item))), false);
	}

	// 해석할 수 없는 IDE 설정은 임의로 대체하지 않고 실제 Ant 컴파일과 결과물로 확인
	static void Unresolved(Path root) throws Exception {
		Fixtures.SourceJar(root);
		List<String> keep = Arrays.asList("one.iml", "two.iml", "old.ipr", "app.jpr", "app.jws",
				"demo.code-workspace", "pom.xml");
		for (String file : keep) {
			Write(root.resolve(file), file.endsWith(".code-workspace") ? "{}" : "<project/>");
		}
		List<String> containers = Arrays.asList("org.eclipse.m2e.MAVEN2_CLASSPATH_CONTAINER",
				"org.eclipse.buildship.core.gradleclasspathcontainer", "org.eclipse.jdt.USER_LIBRARY/company",
				"org.eclipse.jdt.junit.JUNIT_CONTAINER/5", "org.eclipse.jst.j2ee.internal.web.container");
		StringBuilder xml = new StringBuilder("<classpath>");
		for (String container : containers) {
			xml.append("<classpathentry kind='con' path='").append(container).append("'/>");
		}
		Write(root.resolve(".classpath"), xml.append("</classpath>").toString());
		for (String name : Safe.SCM) {
			Write(root.resolve(".settings/team").resolve(name).resolve("keep"), name);
		}
		Write(root.resolve(".settings/team/custom.prefs"), "remove=true");
		Project p = AntAnalyzer.Analyze(root, "");
		Check(p.Analyzed() && p.classpath.isEmpty() && !p.eclipse.NeedsApproval(), p.Summary());
		for (String name : containers) {
			Check(p.Warning().contains(name), p.Warning());
		}
		for (String name : Arrays.asList(".iml", ".ipr", ".jpr", ".jws", ".code-workspace", "pom.xml")) {
			Check(p.Warning().contains(name), p.Warning());
		}
		try (Builds builds = new Builds(IntegrationChecks.Options(), s -> {})) {
			builds.Verify(p);
			Check(p.verified && p.Ready() && !p.Forceable(), p.reason + p.antLog + p.gradleLog);
			Apply.Run(p, false, false);
			Check(root.equals(p.appliedPath) && p.fingerprint.equals(Safe.Snapshot(p.backupPath, null))
					&& Files.notExists(root.resolve(".settings/team/custom.prefs")), p.ApplyDetail());
			for (String name : keep) {
				Check(Safe.Hash(root.resolve(name)).equals(Safe.Hash(p.backupPath.resolve(name))), name);
			}
			for (String name : Safe.SCM) {
				Path path = Paths.get(".settings/team").resolve(name).resolve("keep");
				Check(Files.exists(root.resolve(path)) && Files.notExists(p.backupPath.resolve(path)), name);
			}
			builds.Run(false, root, p);
			Check(Archive.Read(root.resolve("build-gradle/libs/app.jar"), false).files.containsKey("Version.class"), p.gradleLog);
		}
		System.out.println("IDE 컨테이너, 다중 모듈, JDeveloper 및 워크스페이스 안내, 형상관리 정보 유지, 빌드·비교와 재빌드 통과");
	}

	static void Build(Path root) throws Exception {
		Path project = root.resolve("demo");
		Fixtures.SourceJar(project);
		Settings(project);
		Path idea = Library(root, root.resolve("shared/idea lib.jar"), "Idea");
		Path nb = Library(root, root.resolve("shared/netbeans.jar"), "NetBeans");
		Library(root, project.resolve("lib/code.jar"), "Code");
		// 세 IDE가 참조한 JAR이 모두 있어야 컴파일할 수 있음
		Write(project.resolve("src/Version.java"), "public class Version { ide.Idea a; ide.NetBeans b; ide.Code c; }");
		String before = Safe.Snapshot(project, null);
		Project p = AntAnalyzer.Analyze(project, "");
		CheckPaths(p);
		try (Builds builds = new Builds(IntegrationChecks.Options(), s -> {})) {
			builds.Verify(p, q -> true, q -> false, q -> true);
			Check(!p.Ready() && p.antLog.isEmpty() && p.gradleLog.isEmpty(), "IDE JAR 미승인 시 빌드 차단");
			builds.Verify(p, q -> true, q -> true, q -> true);
			Check(p.verified && before.equals(Safe.Snapshot(project, null)), p.reason + "\n" + p.antLog + "\n" + p.gradleLog);
			Apply.Run(p, false, false);
			Check(project.equals(p.appliedPath) && before.equals(Safe.Snapshot(p.backupPath, null)), p.ApplyDetail());
			for (String name : Arrays.asList(IDEA, LIBRARY, NB, CODE)) {
				Check(Safe.Hash(project.resolve(name)).equals(Safe.Hash(p.backupPath.resolve(name))), name);
			}
			Files.delete(idea);
			Files.delete(nb);
			try {
				builds.Run(false, project, p);
			} catch (IOException e) {
				throw new AssertionError(p.gradleLog, e);
			}
			Check(Archive.Read(project.resolve("build-gradle/libs/app.jar"), false).files.containsKey("Version.class"), p.gradleLog);
		}
		System.out.println("IntelliJ IDEA, NetBeans, VS Code JAR 승인·빌드 비교, IDE 파일 유지 및 외부 JAR 없이 재빌드 통과");
	}
}
