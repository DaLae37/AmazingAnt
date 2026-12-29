package com.dalae37.amazingant;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

import static com.dalae37.amazingant.IntegrationChecks.Check;
import static com.dalae37.amazingant.UnitChecks.Write;

final class JunitChecks {
	private static final String CONTAINER = "<classpathentry kind='con' path='org.eclipse.jdt.junit.JUNIT_CONTAINER/4'/>";
	private static final String JUNIT = "junit-4.13.2.jar", HAMCREST = "hamcrest-core-1.3.jar";

	static void Run(Path root) throws Exception {
		Fixtures.SourceJar(root);
		Path cp = Write(root.resolve(".classpath"), "<classpath>" + CONTAINER + "</classpath>");
		Path xml = root.resolve("build.xml");
		Write(xml, new String(Safe.Read(xml), StandardCharsets.UTF_8).replace("includeantruntime=",
				"includes=\"Version.java,demo/**\" excludes=\"demo/**\" includeantruntime="));
		Write(root.resolve("src/demo/Helper.java"), "package demo; import org.junit.Test; public class Helper {}");
		Write(root.resolve("src/Outside.java"), "import junit.framework.TestCase; class Outside extends TestCase {}");
		Write(root.resolve("test/Test.java"), "import org.hamcrest.Matcher; class Test {}");
		Path java = Write(root.resolve("src/Version.java"), "// import org.junit.Assert;\n/* @org.junit.Test */\n"
				+ "public class Version { String text = \"org.hamcrest.Matcher\"; }\n");
		Project unused = AntAnalyzer.Analyze(root, "");
		Check(unused.Analyzed() && unused.junit.present && unused.junit.Summary().contains("참조 없음")
				&& unused.classpath.isEmpty() && !unused.eclipse.NeedsApproval() && !unused.script.contains("junit"), unused.Summary());
		Write(java, "import static org.junit.Assert.*; public class Version { @org.junit.Test public void run() {} }\n");
		Project missing = AntAnalyzer.Analyze(root, "");
		Check(missing.Analyzed() && missing.warnings.toString().contains("JUnit 4") && missing.warnings.toString().contains("Version.java")
				&& missing.warnings.toString().contains("lib") && !missing.script.isEmpty() && missing.classpath.isEmpty(), missing.Summary());

		// 단위 검사는 파일명에 의존하지 않는 클래스 경로 식별만 확인. 실제 JUnit 컴파일은 Build에서 검증
		byte[] code;
		try (InputStream in = JunitChecks.class.getResourceAsStream("JunitChecks.class")) {
			code = Safe.Read(in, Safe.MB);
		}
		Map<String, byte[]> entries = new LinkedHashMap<>();
		entries.put("org/junit/Test.class", code);
		entries.put("org/junit/Assert.class", code);
		entries.put("junit/framework/TestCase.class", code);
		UnitChecks.Library(root.resolve("lib/junit-4.jar"), "4");
		Path first = UnitChecks.Jar(root.resolve("lib/nested/api.jar"), entries, false);
		Project single = AntAnalyzer.Analyze(root, "");
		Check(single.Analyzed() && single.eclipse.NeedsApproval() && single.classpath.equals(Collections.singleton("lib/nested/api.jar"))
				&& single.script.contains("implementation files('lib/nested/api.jar')"), single.Summary());
		Files.copy(first, root.resolve("lib/other.jar"));
		Project duplicate = AntAnalyzer.Analyze(root, "");
		Check(duplicate.Analyzed() && duplicate.warnings.toString().contains("후보") && duplicate.classpath.isEmpty(), duplicate.Summary());
		Write(cp, "<classpath>" + CONTAINER + "<classpathentry kind='lib' path='lib/other.jar'/></classpath>");
		Write(java, "public class Version extends junit.framework.TestCase {}\n");
		Project explicit = AntAnalyzer.Analyze(root, "");
		Check(explicit.Analyzed() && explicit.classpath.equals(Collections.singleton("lib/other.jar"))
				&& explicit.junit.Summary().contains("기존 클래스패스 유지"), explicit.Summary());
		Write(java, "public class Version { org.hamcrest.Matcher<String> matcher; }\n");
		Project hamcrest = AntAnalyzer.Analyze(root, "");
		Check(hamcrest.Analyzed() && hamcrest.warnings.toString().contains("Hamcrest"), hamcrest.Summary());
		Write(cp, "<classpath>" + CONTAINER.replace("/4", "/5") + "</classpath>");
		Check(!AntAnalyzer.Analyze(root, "").junit.present, "JUnit 5 컨테이너를 JUnit 4로 처리하지 않음");
		System.out.println("JUnit 4 컨테이너, 제외 소스, 누락 및 중복 확인, 기존 클래스패스 유지 통과");
	}

	// 테스트에만 로컬 Gradle 8 배포본의 JUnit과 Hamcrest 사용
	private static boolean Libraries(Path lib) throws IOException {
		Files.createDirectories(lib);
		Path home = Paths.get(System.getProperty("gradle.home", ""), "lib");
		if (Files.isRegularFile(home.resolve(JUNIT)) && Files.isRegularFile(home.resolve(HAMCREST))) {
			Files.copy(home.resolve(JUNIT), lib.resolve(JUNIT));
			Files.copy(home.resolve(HAMCREST), lib.resolve(HAMCREST));
			return true;
		}
		String file = "tools/gradle-8.14.9-bin.zip";
		InputStream data = Files.isRegularFile(Paths.get(file)) ? Files.newInputStream(Paths.get(file))
				: JunitChecks.class.getResourceAsStream("/" + file);
		if (data == null) {
			return false;
		}
		Set<String> needed = new HashSet<>(Arrays.asList(JUNIT, HAMCREST));
		try (ZipInputStream zip = new ZipInputStream(data)) {
			ZipEntry entry;
			while (!needed.isEmpty() && (entry = zip.getNextEntry()) != null) {
				String prefix = "gradle-8.14.9/lib/";
				if (entry.getName().startsWith(prefix)) {
					String name = entry.getName().substring(prefix.length());
					if (needed.remove(name)) {
						Files.write(lib.resolve(name), Safe.Read(zip, Safe.MB), StandardOpenOption.CREATE_NEW);
					}
				}
			}
		}
		return needed.isEmpty();
	}

	static void Build(Path root) throws Exception {
		if (!Libraries(root.resolve("lib"))) {
			System.out.println("로컬 Gradle 8 배포본에 JUnit 4 또는 Hamcrest가 없어 JUnit 4 실제 빌드 검사 생략");
			return;
		}
		Fixtures.SourceJar(root);
		Write(root.resolve(".classpath"), "<classpath>" + CONTAINER + "</classpath>");
		Write(root.resolve("src/Version.java"), "import org.junit.Test;\nimport static org.hamcrest.CoreMatchers.is;\n"
				+ "public class Version { @Test public void test() { org.hamcrest.MatcherAssert.assertThat(1, is(1)); } }\n");
		Project p = AntAnalyzer.Analyze(root, "");
		Check(p.Analyzed() && new ArrayList<>(p.classpath).equals(Arrays.asList("lib/" + JUNIT, "lib/" + HAMCREST))
				&& p.eclipse.NeedsApproval(), p.Summary());
		try (Builds builds = new Builds(IntegrationChecks.Options(), s -> {})) {
			builds.Verify(p, q -> true, q -> false);
			Check(!p.Ready() && p.antLog.isEmpty() && p.gradleLog.isEmpty(), "추가 JAR 미승인 시 빌드 차단");
			builds.Verify(p, q -> true, q -> true);
			Check(p.verified && p.eclipseApproved && p.fingerprint.equals(Safe.Snapshot(root, null)),
					p.reason + "\n" + p.antLog + "\n" + p.gradleLog);
			Apply.Run(p, false, false);
			Check(root.equals(p.appliedPath) && Files.exists(p.backupPath.resolve(".classpath"))
					&& Files.notExists(root.resolve(".classpath")), p.ApplyDetail());
			builds.Run(false, root, p);
			Check(Archive.Read(root.resolve("build-gradle/libs/app.jar"), false).files.containsKey("Version.class"), p.gradleLog);
		}
		System.out.println("실제 JUnit 4 및 Hamcrest 승인, Ant·Gradle 빌드 비교, 적용 후 Gradle 재빌드 통과");
	}
}
