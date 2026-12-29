package com.dalae37.amazingant;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static com.dalae37.amazingant.IntegrationChecks.Check;
import static com.dalae37.amazingant.UnitChecks.Write;

final class ForceChecks {
	private static Project Skip(Path root) throws Exception {
		Fixtures.SourceJar(root);
		Write(root.resolve(".classpath"), "<classpath><classpathentry kind='con' path='custom.UNRESOLVED'/>"
				+ "<classpathentry kind='lib' path='lib/missing.jar'/></classpath>");
		Project p = AntAnalyzer.Analyze(root, "");
		Project.Options options = new Project.Options();
		options.mode = Project.Mode.SKIP;
		new Builds(options, line -> {}).Verify(p);
		Check(p.Analyzed() && !p.Ready() && p.Forceable() && p.warnings.size() == 2, p.Summary());
		return p;
	}

	static void Run(Path root) throws Exception {
		Project p = Skip(root.resolve("force"));
		Apply.Run(p, true, false);
		Check(p.appliedPath == null && Files.exists(p.root.resolve("build.xml")), "일반 적용에서 강제 전환 제외");
		Apply.Force(p);
		Check(p.forced && !p.verified && !p.Forceable() && p.applied.equals("강제 전환 완료")
				&& p.fingerprint.equals(Safe.Snapshot(p.backupPath, null)) && Files.exists(p.root.resolve("build.gradle")), p.ApplyDetail());
		Path report = root.resolve("forced.json");
		Report.Save(report, Collections.singletonList(p));
		String json = new String(Safe.Read(report), StandardCharsets.UTF_8);
		Check(json.contains("\"강제 전환\":true") && json.contains("\"검증 성공\":false") && json.contains("missing.jar"), json);

		Project changed = Skip(root.resolve("changed"));
		Write(changed.root.resolve("src/Version.java"), "// changed");
		Apply.Force(changed);
		Check(!changed.Forceable() && !changed.forced && changed.backupPath == null
				&& Files.exists(changed.root.resolve("build.xml")), changed.ApplyDetail());
		Project existing = Skip(root.resolve("existing"));
		Path file = Write(existing.root.resolve("settings.gradle"), "keep");
		Apply.Force(existing);
		Check(existing.appliedPath == null && Arrays.equals(Safe.Read(file), "keep".getBytes(StandardCharsets.UTF_8)), existing.ApplyDetail());

		Path denied = root.resolve("denied");
		Fixtures.SourceJar(denied);
		Write(denied.resolve(".classpath"), "<classpath><classpathentry kind='lib' path='lib/generator.jar'/></classpath>");
		Fixtures.Processor(denied.resolve("lib"));
		Project unapproved = AntAnalyzer.Analyze(denied, "");
		Project.Options options = new Project.Options();
		options.mode = Project.Mode.SKIP;
		try (Builds builds = new Builds(options, s -> {})) {
			builds.Verify(unapproved, q -> true, q -> true, q -> false);
		}
		Apply.Force(unapproved);
		Check(!unapproved.Forceable() && !unapproved.forced && unapproved.reason.contains("미승인")
				&& unapproved.backupPath == null && Files.exists(denied.resolve("build.xml")), "미승인 컴파일러 강제 실행 차단");
		Path clean = root.resolve("clean");
		Fixtures.SourceJar(clean);
		Path build = clean.resolve("build.xml"), marker = Write(clean.resolve("bin/keep"), "keep");
		Write(build, new String(Safe.Read(build), StandardCharsets.UTF_8).replace("name=\"compile\"", "name=\"compile\" depends=\"clean\""));
		Project cleanup = AntAnalyzer.Analyze(clean, "");
		new Builds(new Project.Options(), s -> {}).Verify(cleanup);
		Check(cleanup.skipAnt && cleanup.Forceable() && cleanup.skipped && !cleanup.verified && cleanup.antLog.isEmpty()
				&& cleanup.gradleLog.isEmpty(), cleanup.Summary());
		Apply.Force(cleanup);
		Check(cleanup.forced && Files.exists(marker) && Files.exists(cleanup.backupPath.resolve("bin/keep")), cleanup.ApplyDetail());
		System.out.println("강제 전환 별도 확인, 검증 결과 보존, 변경·덮어쓰기·미승인 확장 차단 통과");
	}

	static void Build(Path root) throws Exception {
		Fixtures.SourceJar(root);
		Write(root.resolve("src/Version.java"), "import org.junit.Test; public class Version { @Test public void check(){} }");
		Write(root.resolve(".classpath"), "<classpath><classpathentry kind='con' path='org.eclipse.jdt.junit.JUNIT_CONTAINER/4'/></classpath>");
		Project p = AntAnalyzer.Analyze(root, "");
		new Builds(IntegrationChecks.Options(), s -> {}).Verify(p);
		Check(p.Forceable() && !p.Ready() && p.ant.equals("실패") && p.antLog.contains("org.junit"), p.Summary() + p.reason + p.antLog);
		Apply.Force(p);
		Check(p.forced && !p.verified && p.ant.equals("실패") && !p.Evaluate(false) && p.root.equals(p.appliedPath)
				&& p.fingerprint.equals(Safe.Snapshot(p.backupPath, null)), p.ApplyDetail());
		System.out.println("실제 JUnit 누락 컴파일 실패 후 강제 전환 및 검증 실패 표시 유지 통과");
	}
}
