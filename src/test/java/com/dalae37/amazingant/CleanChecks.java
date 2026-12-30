package com.dalae37.amazingant;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;

import static com.dalae37.amazingant.IntegrationChecks.Check;
import static com.dalae37.amazingant.UnitChecks.*;

final class CleanChecks {
	// 정리 목록과 롤백 검사용 비교 결과. 실제 빌드 및 적용 후 재빌드는 IntegrationChecks에서 확인
	private static Project Prepare(Project p) throws IOException {
		return Prepare(p, null);
	}

	private static Project Prepare(Project p, Set<String> selected) throws IOException {
		return Prepare(p, selected, null);
	}

	private static Project Prepare(Project p, Set<String> selected, Path antJar) throws IOException {
		Check(p.Analyzed(), p.Review());
		Path work = Files.createTempDirectory(p.root.getParent(), "copy-");
		try {
			Check(p.fingerprint.equals(Safe.Snapshot(p.root, work)), p.name);
			p.eclipseApproved = p.encodingApproved = p.factoryApproved = true;
			p.eclipse.Prepare(p, work);
			p.charset.ConvertCopy(p, work);
			p.clean = CleanProject.Prepare(p, work, p.clean, selected, antJar);
			p.result = new Comparison.Result();
			p.result.left = "a";
			p.result.right = "b";
			p.verifiedFingerprint = p.fingerprint;
			Check(p.Evaluate(false), p.reason);
			return p;
		} finally {
			Safe.RemoveTree(work);
		}
	}

	private static void Rollback(Path parent) throws Exception {
		Path root = parent.resolve("app");
		Fixtures.SourceJar(root);
		Path old = root.resolve("bin/demo/Old$Inner.class");
		Files.createDirectories(old.getParent());
		try (InputStream in = CleanChecks.class.getResourceAsStream("CleanChecks.class")) {
			Files.copy(in, old);
		}
		Path rebuilt = Jar(parent.resolve("rebuilt.jar"), Collections.singletonMap("demo/Old$Inner.class", Files.readAllBytes(old)), false);
		Write(root.resolve("jar/app.jar"), "old");
		Path prefs = Write(root.resolve(".settings/java.prefs"), "prefs");
		Path svn = Write(root.resolve(".settings/.svn/entries"), "svn");
		Path memo = Write(root.resolve(".settings/memo.txt"), "keep");
		Path external = Library(parent.resolve("tools.jar"), "1");
		Write(root.resolve(".classpath"), "<classpath><classpathentry kind='lib' path='../tools.jar'/></classpath>");
		Path legacy = Fixtures.Legacy(root.resolve("src/Legacy.java"), "MS949");
		String original = Safe.Snapshot(root, null);
		Project p = Prepare(AntAnalyzer.Analyze(root, ""), null, rebuilt);
		Check(p.clean.files.contains("bin/demo/Old$Inner.class") && p.clean.directories.containsAll(Arrays.asList("bin", "jar")), p.clean.directories);
		Apply.Run(p, false, false);
		Check(p.applied.contains("삭제 목록") && p.backupPath == null, p.applied);
		Apply.Run(p, false, true, true);
		Check(!p.Forceable() && !p.Ready(), "엄격 검증 실패 시 정리 차단");
		Apply.Force(p);
		Check(p.backupPath == null && original.equals(Safe.Snapshot(root, null)), p.ApplyDetail());
		Apply.Run(p, false, false, true, () -> {
			if (Files.notExists(root.resolve("bin"))) {
				Check(Files.notExists(prefs) && Files.exists(svn) && Files.exists(root.resolve("lib/tools.jar")), "정리 순서");
				throw new IOException("정리 중 실패");
			}
		});
		Check(p.applied.contains("정리 중 실패") && original.equals(Safe.Snapshot(root, null))
				&& original.equals(Safe.Snapshot(p.backupPath, null)) && Files.exists(svn), p.ApplyDetail());
		try {
			Apply.Run(p, false, false, true, () -> {
				if (Files.notExists(old)) {
					Thread.currentThread().interrupt();
				}
			});
			throw new AssertionError("정리 도중 취소 누락");
		} catch (CancellationException expected) {
			Check(Thread.interrupted() && original.equals(Safe.Snapshot(root, null)), "정리 취소 후 복구");
		}
		String script = p.script;
		p.script += "\n";
		Apply.Run(p, false, false, true);
		Check(p.appliedPath == null && p.applied.contains("검증 사본") && original.equals(Safe.Snapshot(root, null)), p.ApplyDetail());
		p.script = script;
		Apply.Run(p, false, false, true);
		Check(root.equals(p.appliedPath) && original.equals(Safe.Snapshot(p.backupPath, null))
				&& Files.exists(svn) && Files.exists(memo) && Files.notExists(old) && Files.notExists(prefs)
				&& Safe.Hash(external).equals(Safe.Hash(root.resolve("lib/tools.jar")))
				&& !Safe.Hash(legacy).equals(Safe.Hash(p.backupPath.resolve("src/Legacy.java"))), p.ApplyDetail());
		try (DirectoryStream<Path> files = Files.newDirectoryStream(parent, ".AmazingAnt-*")) {
			Check(!files.iterator().hasNext(), "정리 임시 폴더 잔여");
		}
	}

	private static void Protected(Path parent) throws Exception {
		Path root = parent.resolve("app"), sibling = parent.resolve("other");
		Fixtures.SourceJar(root);
		Fixtures.SourceJar(sibling);
		Library(root.resolve("shared/common.jar"), "1");
		Library(root.resolve("lib/unused.jar"), "2");
		Library(root.resolve("lib/plugins/optional.JAR"), "3");
		Library(root.resolve("external/unused.jar"), "4");
		Write(root.resolve("lib/plugins/broken.Jar"), "invalid");
		Write(root.resolve("lib/plugins/old.jar.bak"), "old");
		Library(root.resolve("jar/runtime.jar"), "3");
		Write(sibling.resolve(".classpath"), "<classpath><classpathentry kind='lib' path='../app/shared/common.jar'/></classpath>");
		Write(root.resolve("Demo.launch"), "<launchConfiguration type='org.eclipse.jdt.launching.localJavaApplication'>"
				+ "<stringAttribute key='org.eclipse.jdt.launching.MAIN_TYPE' value='Version'/>"
				+ "<stringAttribute key='org.eclipse.jdt.launching.WORKING_DIRECTORY' value='work'/></launchConfiguration>");
		Files.createDirectories(root.resolve("work"));
		List<String> keep = Arrays.asList(".git/HEAD", ".gradle/cache", ".gitignore", ".gitattributes", "LICENSE.txt",
				"child/pom.xml", "child/README", "separate/.git", "separate/data", "checkout/.svn/wc.db", "checkout/File.java");
		for (String file : keep) {
			Write(root.resolve(file), "keep");
		}
		List<Project> all = Workflow.Analyze(parent, "", line -> {});
		Project other = all.get(1);
		other.checked = false;
		Project p = Prepare(all.get(0));
		List<String> jars = Arrays.asList("lib/unused.jar", "lib/plugins/optional.JAR", "lib/plugins/broken.Jar",
				"external/unused.jar", "shared/common.jar", "jar/runtime.jar");
		Check(Collections.disjoint(p.clean.files, jars) && !p.clean.files.contains("lib/plugins/old.jar.bak"), p.clean.files);
		for (String name : jars) {
			Reject(p.clean, name);
		}
		for (String name : keep) {
			Reject(p.clean, name);
		}
		Check(p.classpath.isEmpty() && p.factory.jars.isEmpty() && !p.script.contains("implementation files"), p.script);
		Apply.Run(p, false, false, true);
		Check(root.equals(p.appliedPath) && Files.isDirectory(root.resolve("work")) && Files.notExists(root.resolve("Demo.launch")), p.ApplyDetail());
		for (String file : keep) {
			Check(Files.exists(root.resolve(file)), file);
		}
		for (String name : jars) {
			Check(Safe.Hash(root.resolve(name)).equals(Safe.Hash(p.backupPath.resolve(name))), name);
		}
		Check(Files.exists(root.resolve("lib/plugins/old.jar.bak")), "용도가 불명확한 파일은 기본 유지");
		other.eclipse.Check();
	}

	// 화면에서 체크할 수 없는 경로는 잘못된 선택 목록을 직접 전달해도 거부
	private static void Reject(CleanProject plan, String name) throws IOException {
		Set<String> invalid = new LinkedHashSet<>(plan.selected);
		if (!invalid.remove(name)) {
			invalid.add(name);
		}
		try {
			plan.Validate(invalid);
			throw new AssertionError("정리 선택 차단 실패  " + name);
		} catch (IOException expected) {
			plan.Validate(plan.selected);
		}
	}

	private static void Selection(Path parent) throws IOException {
		Path root = parent.resolve("app");
		Fixtures.SourceJar(root);
		Write(root.resolve(".classpath"), "<classpath/>");
		Write(root.resolve(".settings/keep.prefs"), "keep");
		Write(root.resolve(".settings/delete.prefs"), "delete");
		Write(root.resolve(".idea/workspace.xml"), "<project/>");
		Write(root.resolve("docs/guide.txt"), "guide");
		Write(root.resolve("old.log"), "log");
		Write(root.resolve("keep.tmp"), "temporary");
		Files.createDirectory(root.resolve("empty"));
		List<String> protectedFiles = Arrays.asList("test/Sample.java", "conf/server.properties", "conf/app.xml", "conf/worker.yaml",
				"run.sh", "start.bat", "db/init.sql", "native/helper.dll", "native/libhelper.so", "native/helper.dylib",
				"certs/store.jks", "certs/client.pem", "schema/service.wsdl", "schema/message.xsd");
		for (String name : protectedFiles) {
			Write(root.resolve(name), "keep");
		}
		Project p = Prepare(AntAnalyzer.Analyze(root, ""));
		CleanProject plan = p.clean;
		Check(plan.selected.contains("build.xml") && !plan.entries.get("build.xml").selectable, "build.xml 필수 삭제");
		for (String name : Arrays.asList("build.xml", "../other.txt", "unknown", "docs", "conf", "src/Version.java")) {
			Reject(plan, name);
		}
		for (String name : protectedFiles) {
			CleanProject.Entry item = plan.entries.get(name);
			Check(item != null && !item.selectable && !item.defaultSelected && !plan.selected.contains(name), name);
			Reject(plan, name);
		}
		for (String name : Arrays.asList(".classpath", ".settings/keep.prefs", ".settings/delete.prefs", ".idea/workspace.xml")) {
			CleanProject.Entry item = plan.entries.get(name);
			Check(item != null && item.selectable && item.defaultSelected && plan.selected.contains(name), name);
		}
		for (String name : Arrays.asList("keep.tmp", "src/other.txt", "old.log", "docs", "docs/guide.txt", "empty")) {
			CleanProject.Entry item = plan.entries.get(name);
			Check(item != null && item.selectable && !item.defaultSelected && !plan.selected.contains(name), name);
		}
		// 설정 폴더 전체를 선택하지 않고 그 안의 파일 하나만 삭제
		Set<String> selected = new LinkedHashSet<>(plan.selected);
		selected.removeAll(Arrays.asList(".classpath", ".settings", ".settings/keep.prefs"));
		selected.addAll(Arrays.asList("docs", "docs/guide.txt", "empty"));
		Prepare(p, selected);
		Check(p.clean.selected.equals(selected) && !plan.selected.contains("docs"), "선택 내용과 기존 검증 목록 분리");
		selected.clear();
		Check(p.clean.selected.containsAll(Arrays.asList("docs/guide.txt", ".settings/delete.prefs")), "검증 후 선택 목록 변경 차단");
		Apply.Run(p, false, false, true);
		Check(root.equals(p.appliedPath) && p.fingerprint.equals(Safe.Snapshot(p.backupPath, null)), p.ApplyDetail());
		for (String name : p.clean.selected) {
			Check(Files.notExists(root.resolve(name)) && Files.exists(p.backupPath.resolve(name)), name);
		}
		for (String name : Arrays.asList(".classpath", ".settings/keep.prefs", "keep.tmp", "src/other.txt", "old.log")) {
			Check(Safe.Hash(root.resolve(name)).equals(Safe.Hash(p.backupPath.resolve(name))), name);
		}
		for (String name : protectedFiles) {
			Check(Safe.Hash(root.resolve(name)).equals(Safe.Hash(p.backupPath.resolve(name))), name);
		}
		for (String file : Arrays.asList("report.json", "report.csv")) {
			Path report = parent.resolve(file);
			Report.Save(report, Collections.singletonList(p));
			String text = new String(Safe.Read(report), StandardCharsets.UTF_8);
			Check(text.contains("Clean Project") && text.contains("정리한 파일") && text.contains("docs/guide.txt")
					&& text.contains(".settings/delete.prefs") && !text.contains("keep.tmp") && !text.contains(".settings/keep.prefs"), file);
		}
	}

	private static void Changed(Path root) throws IOException {
		Fixtures.SourceJar(root);
		Path old = Write(root.resolve("old/previous.tmp"), "before");
		Project p = Prepare(AntAnalyzer.Analyze(root, ""));
		Write(old, "after");
		Apply.Run(p, false, false, true);
		Check(!p.Ready() && p.backupPath == null && Files.exists(old) && Files.notExists(root.resolve("build.gradle")), p.ApplyDetail());
		Project race = Prepare(AntAnalyzer.Analyze(root, ""));
		Set<String> selected = new LinkedHashSet<>(race.clean.selected);
		selected.add("old/previous.tmp");
		Prepare(race, selected);
		Path added = root.resolve("old/new.txt");
		Apply.Run(race, false, false, true, () -> {
			if (Files.notExists(old)) {
				Write(added, "new");
			}
		});
		Check(race.appliedPath == null && Files.exists(added) && Files.exists(old) && Files.exists(root.resolve("build.xml"))
				&& Files.notExists(root.resolve("build.gradle")), race.ApplyDetail());
		Project moved = Prepare(AntAnalyzer.Analyze(root, ""));
		Write(root.resolve("old/.git/HEAD"), "new repository");
		Apply.Run(moved, false, false, true);
		Check(moved.appliedPath == null && Files.exists(old) && moved.applied.contains("정리 대상 변경"), moved.ApplyDetail());
		Project.Options options = new Project.Options();
		options.clean = true;
		options.mode = Project.Mode.SKIP;
		new Builds(options, s -> {}).Verify(p);
		Check(!p.Ready() && !p.Forceable() && p.clean == null && p.reason.contains("Clean Project"), p.reason);
		options.mode = Project.Mode.BUILD;
		Write(root.resolve("settings.gradle.kts"), "keep");
		Project existing = AntAnalyzer.Analyze(root, "");
		new Builds(options, s -> {}).Verify(existing);
		Check(!existing.Ready() && existing.reason.contains("기존 파일 유지"), existing.reason);
	}

	static void Run(Path parent) throws Exception {
		Rollback(parent.resolve("rollback"));
		Protected(parent.resolve("protected"));
		Selection(parent.resolve("selection"));
		Changed(parent.resolve("changed"));
		System.out.println("Clean Project 파일·폴더 선택, 보호 경로 차단, 취소·실패 복구, 원본 변경, 하위 프로젝트와 라이브러리 보호 통과");
	}
}
