package com.dalae37.amazingant;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.tools.ToolProvider;

import static com.dalae37.amazingant.IntegrationChecks.Check;
import static com.dalae37.amazingant.UnitChecks.Write;

final class DependencyChecks {
	private static Path Manifest(Path file, String classpath, Map<String, byte[]> files) throws IOException {
		Map<String, byte[]> entries = new LinkedHashMap<>();
		String text = "Manifest-Version: 1.0\r\nClass-Path: " + classpath + "\r\n\r\n";
		entries.put("META-INF/MANIFEST.MF", text.getBytes(StandardCharsets.UTF_8));
		entries.putAll(files);
		return UnitChecks.Jar(file, entries, false);
	}

	private static Path Create(Path root, boolean processor) throws IOException {
		Fixtures.SourceJar(root);
		Write(root.resolve(".classpath"), "<classpath>\n"
				+ "\t<classpathentry kind='con' path='org.eclipse.jdt.junit.JUNIT_CONTAINER/4'/>\n"
				+ "\t<classpathentry kind='lib' path='lib/primary.jar'/>\n"
				+ (processor ? "\t<classpathentry kind='lib' path='lib/generator.jar'/>\n" : "")
				+ "</classpath>\n");
		// 명시적으로 참조한 JAR이 중복 및 순환 참조에 포함되더라도 하위 의존성까지 한 번씩 처리
		Path lib = root.resolve("lib");
		Manifest(lib.resolve("primary.jar"), "secondary.jar secondary.jar", Collections.emptyMap());
		Manifest(lib.resolve("secondary.jar"), "primary.jar sub/answer.jar", Collections.emptyMap());
		return lib;
	}

	static void Run(Path root) throws Exception {
		Path project = root.resolve("demo"), lib = Create(project, false);
		Path secondary = lib.resolve("secondary.jar"), answer = lib.resolve("sub/answer.jar");
		Manifest(answer, "", Collections.singletonMap(Archive.PROCESSOR, "# no providers\n".getBytes(StandardCharsets.UTF_8)));
		Project p = AntAnalyzer.Analyze(project, "");
		Check(p.Analyzed() && p.classpath.equals(new LinkedHashSet<>(Arrays.asList("lib/primary.jar", "lib/secondary.jar", "lib/sub/answer.jar")))
				&& p.libraries.size() == 3 && p.script.contains("lib/sub/answer.jar"), p.Summary());

		// 일반 JAR 목록에만 있는 미사용 JAR과 달리 재귀 참조에서 발견한 프로세서도 사용자 승인 필요
		Path processor = Fixtures.Processor(root.resolve("processor"));
		Files.copy(processor, lib.resolve("generator.jar"));
		Path cp = project.resolve(".classpath");
		Write(cp, new String(Safe.Read(cp), StandardCharsets.UTF_8).replace("</classpath>",
				"<classpathentry kind='lib' path='lib/generator.jar'><attributes><attribute name='test' value='true'/>"
				+ "</attributes></classpathentry></classpath>"));
		Project unused = AntAnalyzer.Analyze(project, "");
		Check(unused.Analyzed() && unused.factory.jars.isEmpty() && !unused.classpath.contains("lib/generator.jar"), unused.Summary());
		Manifest(secondary, "generator.jar", Collections.emptyMap());
		Project indirect = AntAnalyzer.Analyze(project, "");
		Check(indirect.Analyzed() && !indirect.Approved() && indirect.factory.jars.contains("lib/generator.jar"), indirect.Summary());
		Project.Options options = new Project.Options();
		options.mode = Project.Mode.SKIP;
		try (Builds builds = new Builds(options, s -> {})) {
			builds.Verify(indirect, q -> true, q -> true, q -> false);
			Check(!indirect.Ready() && !indirect.skipped && !indirect.factoryApproved, "검증 생략 시 간접 참조 프로세서 미승인");
			builds.Verify(indirect, q -> true, q -> true, q -> true);
			Check(indirect.Ready() && indirect.skipped && indirect.factoryApproved, indirect.reason);
		}
		Manifest(secondary, "missing.jar", Collections.emptyMap());
		Apply.Run(indirect, true, false);
		Check(!indirect.Ready() && Files.exists(project.resolve("build.xml")) && Files.notExists(project.resolve("build.gradle")),
				"변환 후 간접 참조 JAR 변경 감지");

		Project missing = AntAnalyzer.Analyze(project, "");
		Check(missing.Analyzed() && missing.Warning().contains("secondary.jar") && missing.Warning().contains("missing.jar"), missing.Summary());
		for (String value : Arrays.asList("https://example.invalid/remote.jar", ".svn/protected.jar", "../.git/hidden.jar",
				"../../outside.jar", "%2e%2e/escape.jar", "file:/tmp/unsafe.jar", "x.jar?token=privateValue")) {
			if (value.startsWith(".svn/")) {
				UnitChecks.Library(lib.resolve(value), "1");
			}
			Manifest(secondary, value, Collections.emptyMap());
			Project blocked = AntAnalyzer.Analyze(project, "");
			Check(!blocked.Analyzed() && blocked.script.isEmpty() && !blocked.Summary().contains("privateValue") && blocked.review.stream().anyMatch(line ->
					line.contains("secondary.jar") && line.contains("Class-Path")), blocked.review);
		}
		// 기존 lib 경로에 없었지만 나중에 외부 Class-Path에서 발견한 프로세서도 승인을 받아야 함
		Path later = root.resolve("later");
		Fixtures.SourceJar(later);
		Path xml = later.resolve("build.xml");
		Write(xml, new String(Safe.Read(xml), StandardCharsets.UTF_8)
				.replace("<javac ", "<javac classpath='lib/generator.jar' "));
		Manifest(processor.getParent().resolve("parent.jar"), "generator.jar", Collections.emptyMap());
		Write(later.resolve(".classpath"), "<classpath><classpathentry kind='lib' path='../processor/parent.jar'/></classpath>");
		Project resolved = AntAnalyzer.Analyze(later, "");
		Check(resolved.Analyzed() && resolved.warnings.isEmpty() && resolved.factory.implicit
				&& resolved.factory.jars.contains("lib/generator.jar") && !resolved.Approved(), resolved.Summary());
		try (Builds builds = new Builds(options, s -> {})) {
			builds.Verify(resolved, q -> true, q -> true, q -> false);
			Check(!resolved.Ready() && !resolved.Forceable(), "복사 예정인 컴파일러 확장 미승인");
		}
		Path pref = Write(later.resolve(".settings/org.eclipse.jdt.apt.core.prefs"), "org.eclipse.jdt.apt.aptEnabled=false\n");
		Project disabled = AntAnalyzer.Analyze(later, "");
		Check(disabled.Analyzed() && disabled.factory.jars.isEmpty() && disabled.script.contains("-proc:none"), disabled.Summary());
		Files.delete(pref);
		Write(later.resolve(".factorypath"), "<factorypath><factorypathentry kind='EXTJAR' enabled='false'"
				+ " id='../processor/generator.jar'/></factorypath>");
		Project excluded = AntAnalyzer.Analyze(later, "");
		Check(excluded.Analyzed() && excluded.factory.jars.isEmpty() && excluded.script.contains("-proc:none"), excluded.Summary());
		System.out.println("JAR 순환·중복 참조, 빈 Class-Path, 간접 프로세서 승인, 원본 변경 및 잘못된 경로 차단 통과");
	}

	static void Build(Path root) throws Exception {
		Path project = root.resolve("demo"), lib = Create(project, true);
		Path svn = Write(project.resolve(".settings/.svn/entries"), "original");
		Path prefs = Write(project.resolve(".settings/org.eclipse.jdt.core.prefs"), "eclipse.preferences.version=1\n");
		Files.copy(Fixtures.Processor(root.resolve("processor"), true), lib.resolve("generator.jar"));
		// 재귀 참조로 찾은 클래스와 프로세서가 생성한 클래스가 모두 있어야 컴파일할 수 있음
		Path source = Write(root.resolve("Answer.java"), "package support; public class Answer { public static int value() { return 37; } }");
		Check(ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none", "-d", root.toString(), source.toString()) == 0,
				"하위 의존성 컴파일");
		Manifest(lib.resolve("sub/answer.jar"), "", Collections.singletonMap("support/Answer.class", Safe.Read(root.resolve("support/Answer.class"))));
		Write(project.resolve("src/Version.java"), "public class Version {\n"
				+ "\tpublic static int value() { return support.Answer.value() + generated.Answer.value(); }\n"
				+ "}\n");
		String before = Safe.Snapshot(project, null), svnHash = Safe.Hash(svn);
		Project p = AntAnalyzer.Analyze(project, "");
		Check(p.Analyzed() && p.script.contains("lib/sub/answer.jar") && p.script.contains("annotationProcessor")
				&& p.factory.jars.contains("lib/generator.jar") && p.factory.jars.contains("lib/sub/answer.jar") && !p.Approved(), p.Summary());
		try (Builds builds = new Builds(IntegrationChecks.Options(), s -> {})) {
			builds.Verify(p, q -> true, q -> true, q -> false);
			Check(!p.Ready() && !p.factoryApproved && p.antLog.isEmpty() && p.gradleLog.isEmpty(), "프로세서 미승인 시 빌드 차단");
			builds.Verify(p, q -> true, q -> true, q -> true);
			Check(p.verified && p.factoryApproved && p.ant.equals("성공") && p.gradle.equals("성공"),
					p.reason + "\n" + p.antLog + "\n" + p.gradleLog);
			Check(p.result.files.stream().anyMatch(line -> line.contains("  generated/Answer.class  ")), p.result.Summary());
			Check(before.equals(Safe.Snapshot(project, null)) && svnHash.equals(Safe.Hash(svn)), "빌드 검증 중 원본 변경");
			Apply.Run(p, false, false);
			Check(project.equals(p.appliedPath) && before.equals(Safe.Snapshot(p.backupPath, null))
					&& Files.notExists(p.backupPath.resolve(".settings/.svn")) && Files.notExists(prefs)
					&& Files.notExists(project.resolve(".classpath")) && svnHash.equals(Safe.Hash(svn)), p.ApplyDetail());
			try {
				builds.Run(false, project, p);
			} catch (IOException e) {
				throw new AssertionError(p.gradleLog, e);
			}
			Archive jar = Archive.Read(project.resolve("build-gradle/libs/app.jar"), false);
			Check(jar.files.containsKey("Version.class") && jar.files.containsKey("generated/Answer.class")
					&& svnHash.equals(Safe.Hash(svn)), jar.order);
		}
		System.out.println("JUnit 4 컨테이너, SVN 보존, Class-Path 재귀 참조 및 프로세서 승인 후 실제 빌드·비교와 적용 후 재빌드 통과");
	}

	private static Path Plugin(Path root, Path jar) throws IOException {
		Path source = Write(root.resolve("Extension.java"), "package fixture;\n"
				+ "import com.sun.source.util.*;\n"
				+ "public class Extension implements Plugin {\n"
				+ "\tpublic String getName() { return \"demo\"; }\n"
				+ "\tpublic boolean autoStart() { return true; }\n"
				+ "\tpublic void init(JavacTask task, String... args) { System.out.println(\"AMAZINGANT_PLUGIN_STARTED\"); }\n"
				+ "}\n");
		Path api = Write(root.resolve("Api.java"), "package fixture; public class Api { public static int value() { return 37; } }");
		// JDK 8에서는 Plugin 인터페이스가 tools.jar에 포함됨
		Path compiler = Paths.get(new Project.Options().jdk, "lib/tools.jar");
		Check(ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none", "-classpath", compiler.toString(),
				"-d", root.toString(), source.toString(), api.toString()) == 0, "테스트용 javac 플러그인 컴파일");
		Map<String, byte[]> items = new LinkedHashMap<>();
		items.put("fixture/Api.class", Safe.Read(root.resolve("fixture/Api.class")));
		items.put("fixture/Extension.class", Safe.Read(root.resolve("fixture/Extension.class")));
		items.put("META-INF/services/com.sun.source.util.Plugin", "fixture.Extension\n".getBytes(StandardCharsets.UTF_8));
		return UnitChecks.Jar(jar, items, false);
	}

	private static boolean AutoStart() {
		try {
			Class.forName("com.sun.source.util.Plugin").getMethod("autoStart");
			return true;
		} catch (ReflectiveOperationException e) {
			return false;
		}
	}

	static void External(Path root) throws Exception {
		Path project = root.resolve("demo"), lib = project.resolve("lib");
		Fixtures.SourceJar(project);
		Write(project.resolve(".classpath"), "<classpath><classpathentry kind='lib' path='../shared/root.jar'/></classpath>");
		Write(project.resolve("src/Version.java"), "public class Version { int value = fixture.Api.value(); }");
		Path direct = Manifest(root.resolve("shared/root.jar"), "sub/helper%20one.jar", Collections.emptyMap());
		Path plugin = Plugin(root.resolve("plugin"), root.resolve("shared/sub/helper one.jar"));
		Path local = lib.resolve("root.jar"), helper = lib.resolve("sub/helper one.jar");
		String before = Safe.Snapshot(project, null), hash = Safe.Hash(plugin);
		Project p = AntAnalyzer.Analyze(project, "");
		Check(p.Analyzed() && p.script.contains("lib/sub/helper one.jar") && !p.script.contains("../shared")
				&& p.eclipse.libraryCopies == 2 && p.dependencies.Summary().contains(plugin.toString())
				&& p.eclipse.NeedsApproval() && !p.Approved(), p.Summary());
		boolean auto = AutoStart();
		try (Builds builds = new Builds(IntegrationChecks.Options(), s -> {})) {
			builds.Verify(p, q -> true, q -> false, q -> true);
			Check(!p.Ready() && !p.eclipseApproved && p.antLog.isEmpty() && p.gradleLog.isEmpty(), "외부 JAR 미승인 시 빌드 차단");
			builds.Verify(p, q -> true, q -> true, q -> false);
			Check(!p.Ready() && p.eclipseApproved && !p.factoryApproved && p.antLog.isEmpty() && p.gradleLog.isEmpty(),
					"간접 참조 플러그인 미승인 시 빌드 차단");
			builds.Verify(p, q -> true, q -> true, q -> true);
			Check(p.verified && p.factoryApproved && (!auto || p.antLog.contains("AMAZINGANT_PLUGIN_STARTED")
					&& p.gradleLog.contains("AMAZINGANT_PLUGIN_STARTED")), p.reason + "\n" + p.antLog + "\n" + p.gradleLog);
			Check(before.equals(Safe.Snapshot(project, null)) && Files.notExists(lib), "검증 중 외부 JAR 복사 금지");
			// 새 하위 폴더까지 복사된 이후 실패하면 현재 폴더와 외부 JAR 모두 그대로 유지
			Apply.Run(p, false, false, () -> {}, () -> {
				Check(hash.equals(Safe.Hash(helper)), "간접 참조 JAR 복사 확인");
				throw new IOException("하위 폴더 복사 후 실패");
			});
			Check(p.applied.contains("하위 폴더 복사 후 실패") && Files.notExists(lib)
					&& before.equals(Safe.Snapshot(project, null)) && hash.equals(Safe.Hash(plugin)), p.ApplyDetail());
			Apply.Run(p, false, false);
			Check(project.equals(p.appliedPath) && hash.equals(Safe.Hash(helper)) && Safe.Hash(direct).equals(Safe.Hash(local))
					&& before.equals(Safe.Snapshot(p.backupPath, null)), p.ApplyDetail());
			Files.delete(plugin);
			Files.delete(direct);
			try {
				builds.Run(false, project, p);
			} catch (IOException e) {
				throw new AssertionError(p.gradleLog, e);
			}
			Check((!auto || p.gradleLog.contains("AMAZINGANT_PLUGIN_STARTED"))
					&& Archive.Read(project.resolve("build-gradle/libs/app.jar"), false).files.containsKey("Version.class"), p.gradleLog);
		}
		System.out.println("외부 Class-Path 하위 경로 및 공백 처리, javac 플러그인 승인"
				+ (auto ? "·실행" : "") + ", 적용 실패 복구 및 외부 JAR 없이 재빌드 통과");
	}
}
