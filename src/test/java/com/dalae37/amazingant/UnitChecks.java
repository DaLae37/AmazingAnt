package com.dalae37.amazingant;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import javax.imageio.ImageIO;

import static com.dalae37.amazingant.IntegrationChecks.Check;

public final class UnitChecks {
	private static int count;

	interface Checked {
		void Run() throws Exception;
	}

	private static void Reject(Checked test) throws Exception {
		try {
			test.Run();
			throw new AssertionError("차단 실패");
		} catch (IOException expected) {
			count++;
		}
	}

	static Path Write(Path file, String value) throws IOException {
		Files.createDirectories(file.getParent());
		return Files.write(file, value.getBytes(StandardCharsets.UTF_8));
	}

	static Path Jar(Path file, Map<String, byte[]> items, boolean stored) throws IOException {
		Files.createDirectories(file.getParent());
		try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file))) {
			for (Map.Entry<String, byte[]> item : items.entrySet()) {
				ZipEntry entry = new ZipEntry(item.getKey());
				entry.setTime(stored ? 1600000000000L : 1700000000000L);
				byte[] bytes = item.getValue();
				if (stored) {
					CRC32 crc = new CRC32();
					crc.update(bytes);
					entry.setMethod(ZipEntry.STORED);
					entry.setSize(bytes.length);
					entry.setCrc(crc.getValue());
				}
				out.putNextEntry(entry);
				out.write(bytes);
				out.closeEntry();
			}
		}
		return file;
	}

	private static byte[] Bytes(String value) {
		return value.getBytes(StandardCharsets.UTF_8);
	}

	static Path Library(Path file, String version) throws IOException {
		Map<String, byte[]> data = new LinkedHashMap<>();
		data.put("META-INF/maven/demo/tools/pom.properties", Bytes("groupId=demo\nartifactId=tools\nversion=" + version));
		data.put("META-INF/MANIFEST.MF", Bytes("Manifest-Version: 1.0\r\nCreated-By: unit\r\n\r\n"));
		return Jar(file, data, false);
	}

	private static void Compare(Path root) throws Exception {
		Map<String, byte[]> items = new LinkedHashMap<>();
		String manifest = "META-INF/MANIFEST.MF";
		items.put(manifest, Bytes("Manifest-Version: 1.0\r\nAnt-Version: old\r\n\r\n"));
		items.put("config.txt", Bytes("설정"));
		byte[] code;
		try (InputStream in = UnitChecks.class.getResourceAsStream("UnitChecks.class")) {
			code = Safe.Read(in, Safe.MB);
		}
		items.put("Demo.class", code);
		items.put("lib/test.jar", Files.readAllBytes(Library(root.resolve("test.jar"), "1.0")));
		Path a = Jar(root.resolve("a.jar"), items, false);
		Path b = root.resolve("b.jar");
		Comparison.Result same = Comparison.Compare(a, a);
		Check(same.Success(true) && same.Status().equals(Comparison.BINARY) && same.Summary().contains("52.0"), same.Summary());
		items.remove(manifest);
		items.put(manifest, Bytes("Manifest-Version: 1.0\nCreated-By: new\n\n"));
		Comparison.Result content = Comparison.Compare(a, Jar(b, items, true));
		Check(content.Success(false) && !content.Success(true) && content.packaging.size() >= 4, content.Summary());
		items.put(manifest, Bytes("Manifest-Version: 1.0\nMain-Class: demo.App\n\n"));
		code[7]++;
		items.remove("config.txt");
		items.put("added.txt", Bytes("추가"));
		items.put("lib/test.jar", Files.readAllBytes(Library(root.resolve("test.jar"), "2.0")));
		Comparison.Result different = Comparison.Compare(a, Jar(b, items, false));
		Check(!different.Success(false) && different.types.containsAll(Arrays.asList("클래스 불일치", "리소스 불일치",
				"라이브러리 불일치", "Manifest 불일치")) && different.Summary().contains("누락")
				&& different.Summary().contains("추가") && different.Summary().contains("53.0"), different.Summary());
		count += 3;
		Reject(() -> Archive.Read(Write(b, "broken"), false));
		Reject(() -> Archive.Read(Jar(b, Collections.singletonMap("../out", Bytes("x")), false), false));
		Reject(() -> Archive.Read(Jar(b, Collections.singletonMap("demo.class", Bytes("bad")), false), false));
		Reject(() -> Archive.Read(Jar(b, Collections.singletonMap("META-INF/MANIFEST.MF", new byte[3 * Safe.MB]), false), false));
	}

	private static void SourceJars(Path root) throws Exception {
		String file = "demo/Legacy.java";
		String text = "class Legacy { String name = \"가나다\"; }\r\n";
		Path a = Jar(root.resolve("legacy.jar"), Collections.singletonMap(file, text.getBytes("MS949")), false);
		Path b = Jar(root.resolve("utf8.jar"), Collections.singletonMap(file, Bytes(text)), false);
		Comparison.Result same = Comparison.Compare(a, b);
		Check(same.Success(false) && !same.Success(true) && same.Status().equals(Comparison.ENCODING)
				&& same.encodings.size() == 1 && same.differences.isEmpty() && same.Summary().contains(file), same.Summary());
		Check(Comparison.Compare(b, a).Success(false), "역방향 소스 비교");
		Check(!Comparison.Compare(a, b, new SourceEncoding("UTF-8", "")).Success(false), "승인하지 않은 인코딩 차이");
		Path bom = Jar(root.resolve("bom.jar"), Collections.singletonMap(file, Bytes("\ufeff" + text)), false);
		Check(Comparison.Compare(bom, b).Status().equals(Comparison.ENCODING), "UTF-8 BOM 구분");
		for (String edit : Arrays.asList(text.replace("가나다", "가나바"), text.replace("\r\n", "\n"), text + " ", text + "// comment")) {
			Comparison.Result diff = Comparison.Compare(a, Jar(b, Collections.singletonMap(file, Bytes(edit)), false));
			Check(!diff.Success(false) && diff.Status().contains("소스 불일치") && diff.encodings.isEmpty()
					&& diff.differences.get(0).contains("내용 변경"), diff.Summary());
		}
		Comparison.Result broken = Comparison.Compare(a, Jar(b, Collections.singletonMap(file, new byte[]{(byte)0xb0}), false));
		Check(!broken.Success(false) && broken.Summary().contains("인코딩 판별 불가"), broken.Summary());
		Path other = Jar(root.resolve("other.jar"), Collections.singletonMap("demo/Other.java", Bytes(text)), false);
		Comparison.Result missing = Comparison.Compare(a, other);
		Check(!missing.Success(false) && missing.Summary().contains("누락") && missing.Summary().contains("추가"), missing.Summary());
		Map<String, byte[]> files = new HashMap<>();
		files.put(file, text.getBytes("MS949"));
		files.put("readme.txt", text.getBytes("MS949"));
		Jar(a, files, false);
		files.replaceAll((name, data) -> Bytes(text));
		Comparison.Result mixed = Comparison.Compare(a, Jar(b, files, false));
		Check(!mixed.Success(false) && mixed.Status().equals("리소스 불일치") && mixed.encodings.size() == 1, mixed.Summary());
		count += 11;
	}

	private static void Projects(Path root) throws Exception {
		Path a = root.resolve("가"), b = root.resolve("나");
		Fixtures.Create(a, b);
		Library(a.resolve("lib/tools-1.0.jar"), "1.0");
		Library(a.resolve("lib/duplicate.jar"), "1.0");
		Library(b.resolve("lib/tools-2.0.jar"), "2.0");
		Library(b.resolve("lib/tools-1.0.jar"), "1.0");
		Jar(b.resolve("lib/no-info-1.2.jar"), Collections.singletonMap("r", Bytes("ok")), false);
		Jar(b.resolve("lib/pom.jar"), Collections.singletonMap("pom.xml",
				Bytes("<project><groupId>x</groupId><artifactId>pom</artifactId><version>9</version></project>")), false);
		Write(b.resolve("lib/bad.jar"), "wrong");
		List<Project> list = Workflow.Analyze(root, "", s -> {});
		Check(list.size() == 2, list.size());
		Project hello = list.get(0), second = list.get(1);
		Check(hello.script.contains("options.debug = true") && hello.script.contains("exclude 'private*'")
				&& hello.script.contains("demo.Hello") && second.script.contains("options.release"), hello.Summary());
		Check(hello.conflicts.toString().contains("중복 JAR") && hello.conflicts.toString().contains("프로젝트 간 버전 차이")
				&& second.conflicts.toString().contains("손상"), hello.conflicts);
		Check(second.libraries.toString().contains("x:pom:9") && second.libraries.toString().contains("파일명 추정"), second.libraries);
		second.name = "=SUM(1,2)";
		second.notes.add("password=privateValue");
		Path csv = root.resolve("보고서.csv"), json = root.resolve("보고서.json");
		Report.Save(csv, list);
		Report.Save(json, list);
		String csvText = new String(Safe.Read(csv), StandardCharsets.UTF_8);
		String jsonText = new String(Safe.Read(json), StandardCharsets.UTF_8);
		Check(csvText.startsWith("\ufeff") && csvText.contains("'=SUM") && !csvText.contains("privateValue")
				&& jsonText.contains("\"라이브러리\":[{") && !jsonText.contains("privateValue"), "보고서 오류");
		Check(jsonText.contains("컴파일 인코딩") && !jsonText.contains("기존 Ant JAR") && csvText.contains("검증 생략"), "보고서 인코딩 및 검증 상태");
		Reject(() -> Report.Save(csv, list));
		count += 6;
	}

	private static void JarInputs(Path root) throws Exception {
		Fixtures.SourceJar(root);
		Project p = AntAnalyzer.Analyze(root, "jar");
		Check(p.review.isEmpty() && p.contents.size() == 2 && p.classes.equals("bin"), p.Summary());
		Check(p.script.contains("from(sourceSets.main.output) {\n\t\tinclude '**/*.class'")
				&& p.script.contains("from('src') {\n\t\tinclude '**/*.java'") && !p.script.contains("from('bin')"), p.script);
		Check(p.classpath.isEmpty() && p.script.contains("'Main-Class': 'Version'")
				&& p.script.contains("'Class-Path': 'runtime.jar'"), p.script);
		Path xml = root.resolve("build.xml");
		String original = new String(Safe.Read(xml), StandardCharsets.UTF_8);
		Write(xml, original.replace("</jar>", "</jar><jar destfile='jar/other.jar' basedir='bin'/>"));
		Project multiple = AntAnalyzer.Analyze(root, "jar");
		Check(multiple.review.contains("다중 JAR 검토 필요") && multiple.script.isEmpty(), multiple.Summary());
		Write(xml, original.replace("<fileset dir=\"${classes.dir}\" includes=\"**/*.class\"/>", ""));
		Project missing = AntAnalyzer.Analyze(root, "jar");
		Check(missing.review.contains("JAR에 javac 출력 디렉터리 없음") && missing.script.isEmpty(), missing.Summary());
		count += 5;
	}

	private static void Encodings(Path root) throws Exception {
		Fixtures.SourceJar(root);
		Path xml = root.resolve("build.xml");
		String text = new String(Safe.Read(xml), StandardCharsets.UTF_8);
		Write(xml, text.replace("<javac ", "<javac excludes='skip/**' "));
		Path ignored = Write(root.resolve("src/skip/Ignored.java"), "");
		Files.write(ignored, new byte[]{(byte)0xff});
		Fixtures.Legacy(root.resolve("src/Legacy.java"), "MS949");
		Path version = Write(root.resolve("src/Version.java"), "public class Version { String test = \"가\"; }");
		Project p = AntAnalyzer.Analyze(root, "");
		Check(p.Analyzed() && p.charset.changes.size() == 1 && p.charset.Summary().contains("MS949 / EUC-KR 호환")
				&& !p.charset.Summary().contains("Ignored"), p.charset.Summary());
		Check(!p.script.contains("prepareJavaSources") && !p.script.contains("src/Legacy.java")
				&& p.script.contains("options.encoding = 'UTF-8'"), p.script);
		Reject(() -> p.charset.PrepareAnt(p, p.root));
		SourceEncoding korean = SourceEncoding.Scan(p, "MS949");
		Check(korean.changes.size() == 1 && korean.changes.get("src/Version.java").from.equals("UTF-8"), korean.Summary());
		Write(version, "class Version { String test = \"문자\"; }");
		Check(SourceEncoding.Scan(p, "MS949").Summary().contains("여러 인코딩"), "동시에 해석 가능한 파일 표시");
		Write(version, "class Version { String test = \"😀\"; }");
		SourceEncoding lossy = SourceEncoding.Scan(p, "EUC-KR");
		Check(lossy.errors.size() == 1 && lossy.Summary().contains("문자 손실"), lossy.Summary());
		Files.write(version, new byte[]{(byte)0xff});
		Project unknown = AntAnalyzer.Analyze(root, "");
		Check(!unknown.Analyzed() && unknown.script.isEmpty() && unknown.charset.Summary().contains("판별 불가"), unknown.charset.Summary());
		Project.Options options = new Project.Options();
		options.mode = Project.Mode.SKIP;
		new Builds(options, m -> {}).Verify(unknown);
		Check(!unknown.Ready() && !unknown.skipped, "판별 불가 소스 검증 생략 차단");
		Write(version, "class Version {}");
		Write(xml, text.replace("encoding=\"UTF-8\"", "excludes='skip/**'"));
		Project defaultCharset = AntAnalyzer.Analyze(root, "");
		Check(defaultCharset.encoding.isEmpty() && defaultCharset.charset.target.equals("UTF-8")
				&& defaultCharset.script.contains("options.encoding = 'UTF-8'"), defaultCharset.Summary());
		Write(xml, text.replace("encoding=\"UTF-8\"", "encoding='not-supported' excludes='skip/**'"));
		Check(!AntAnalyzer.Analyze(root, "").Analyzed(), "미지원 인코딩 차단");
		Project changed = AntAnalyzer.Analyze(root, "", Collections.singletonMap(SourceEncoding.Key(root), "MS949"));
		Check(changed.Analyzed() && changed.charset.changes.isEmpty() && changed.script.contains("options.encoding = 'MS949'"), changed.Summary());
		count += 10;
	}

	private static void Safety(Path root) throws Exception {
		Files.createDirectories(root.resolve("src"));
		Path xml = root.resolve("build.xml");
		String start = "<project default='jar'><target name='jar' depends='init'><javac srcdir='src' destdir='classes'/><jar destfile='a.jar' basedir='classes'/></target><target name='init'>";
		String end = "</target></project>";
		for (String task : Arrays.asList("<property name='build.compiler' value='external'/>", "<delete dir='old'/>", "<exec executable='tool'/>", "<get src='http://invalid'/>",
				"<custom/>", "<mkdir dir='../outside'/>", "<mkdir dir='/outside'/>", "<mkdir dir='${missing}'/>",
				"<property file='../config'/>", "<mkdir dir='ok' if='yes'/>")) {
			Write(xml, start + task + end);
			Project p = AntAnalyzer.Analyze(root, "");
			new Builds(new Project.Options(), msg -> {}).Verify(p);
			Check(!p.review.isEmpty() && !p.verified && p.ant.equals("대기") && p.script.isEmpty(), task);
			count++;
		}
		Write(xml, "<!DOCTYPE project [<!ENTITY x SYSTEM 'file:///missing'>]><project name='&x;'/>");
		Check(AntAnalyzer.Analyze(root, "").review.toString().contains("DOCTYPE"), "XXE");
		Write(xml, start + end.replace("</project>", "<target name='deploy'><exec executable='publish'/></target></project>"));
		Check(AntAnalyzer.Analyze(root, "").review.isEmpty() && !AntAnalyzer.Analyze(root, "deploy").review.isEmpty(), "Target 선택");
		Write(xml, "<project default='shared.jar'><include file='shared.xml'/></project>");
		Write(root.resolve("shared.xml"), start.replace("<project ", "<project name='shared' ") + end);
		Check(AntAnalyzer.Analyze(root, "").review.isEmpty(), "include");
		Write(xml, start.replace("srcdir='src'", "srcdir='src' classpath='lib/missing.jar'") + end);
		Project p = AntAnalyzer.Analyze(root, "");
		Check(!p.warnings.isEmpty() && p.libraries.get(0).status.equals("누락"), p.warnings);
		Apply.Run(p, true, false);
		Check(!Files.exists(root.resolve("build.gradle")), "실패 프로젝트 적용 차단");
		Reject(() -> Safe.Relative("C:\\external"));
		Check(!Safe.Redact("Authorization: Bearer secretValue").contains("secretValue"), "로그 노출");
		count += 6;
	}

	// 적용 조건과 롤백만 확인하기 위한 비교 결과. 실제 빌드는 IntegrationChecks에서 확인
	private static Project Verified(Path root) throws IOException {
		Project p = AntAnalyzer.Analyze(root, "");
		p.result = new Comparison.Result();
		p.result.left = "a";
		p.result.right = "b";
		p.verifiedFingerprint = p.fingerprint;
		Check(p.Evaluate(false), p.review);
		return p;
	}

	private static void BackupChecks(Path root) throws Exception {
		Path source = root.resolve("업무 프로젝트"), second = root.resolve("second");
		Fixtures.Create(source, second);
		Write(source.resolve(".git/HEAD"), "original");
		Write(source.resolve(".svn/entries"), "original");
		Write(source.resolve(".gradle/cache"), "cache");
		Write(source.resolve("resources/.hidden"), "hidden");
		Write(source.resolve("app.properties"), "app.mode=local");
		Write(source.resolve("dist/hello.jar"), "existing");
		Path xml = source.resolve("build.xml");
		Write(xml, new String(Safe.Read(xml), StandardCharsets.UTF_8).replace("<import ",
				"<property file='app.properties'/><import "));
		String original = Safe.Snapshot(source, null);
		Project p = Verified(source);
		Check(p.antFiles.equals(new LinkedHashSet<>(Arrays.asList("build.xml", "build.properties", "config/compile.xml"))), p.antFiles);
		Path backup = root.resolve("업무 프로젝트_ant");
		Path settings = Write(source.resolve("settings.gradle.dcl"), "keep");
		Apply.Run(p, true, false);
		Check(!Files.exists(backup) && p.applied.contains("기존 파일") && Arrays.equals(Safe.Read(settings), Bytes("keep")), "기존 설정 유지");
		Files.delete(settings);
		p.checked = false;
		Apply.Run(p, true, false);
		Check(!Files.exists(backup) && p.applied.contains("보류"), "미선택 전환 차단");
		p.checked = true;
		Apply.Run(p, true, true);
		Check(!Files.exists(backup) && !p.verified, "엄격 검증 실패 시 전환 차단");
		count += 4;

		Path keep = Write(backup.resolve("keep.txt"), "이전 백업");
		Write(backup.resolve("build.xml"), "이전 Ant 설정");
		Check(AntAnalyzer.Discover(root).size() == 2 && !AntAnalyzer.Discover(root).contains(backup), "전환 전 기존 백업 보호");
		count++;
		Path occupied = Write(root.resolve("업무 프로젝트_ant_1"), "이전 파일");
		Project ready = Verified(source);
		Path target = root.resolve("업무 프로젝트_ant_2");
		Check(target.equals(AntBackup.Next(ready)), "한글 폴더명 기준 백업 번호");
		Apply.Run(ready, true, false);
		Check(source.equals(ready.appliedPath) && target.equals(ready.backupPath)
				&& original.equals(Safe.Snapshot(target, null)), ready.ApplyDetail());
		Check(Arrays.equals(Safe.Read(keep), Bytes("이전 백업")) && Arrays.equals(Safe.Read(occupied), Bytes("이전 파일")), "기존 백업과 파일 보존");
		Check(!Files.exists(target.resolve(".git")) && !Files.exists(target.resolve(".svn")) && !Files.exists(target.resolve(".gradle"))
				&& Files.isRegularFile(source.resolve(".git/HEAD")) && Files.isRegularFile(source.resolve(".svn/entries"))
				&& Files.isRegularFile(source.resolve(".gradle/cache")), "형상관리 및 캐시 유지");
		for (String file : ready.antFiles) {
			Check(!Files.exists(source.resolve(file)) && Files.isRegularFile(target.resolve(file)), file);
		}
		for (String file : Arrays.asList("src/demo/Hello.java", "resources/.hidden", "app.properties", "dist/hello.jar")) {
			Check(Safe.Hash(source.resolve(file)).equals(Safe.Hash(target.resolve(file))), file);
		}
		Check(Files.isRegularFile(source.resolve("build.gradle")) && Files.isRegularFile(source.resolve("settings.gradle"))
				&& !Files.exists(target.resolve("build.gradle")), "현재 폴더에서만 Gradle 전환");
		Check(AntAnalyzer.Discover(root).equals(Collections.singletonList(second))
				&& AntAnalyzer.Discover(target).equals(Collections.singletonList(target)), "자동 탐색에서만 백업 제외");
		Apply.Run(ready, true, false);
		Check(!Files.exists(root.resolve("업무 프로젝트_ant_3")), "적용 완료 중복 처리 방지");
		for (String type : Arrays.asList("json", "csv")) {
			Path file = root.resolve("backup." + type);
			Report.Save(file, Collections.singletonList(ready));
			String text = new String(Safe.Read(file), StandardCharsets.UTF_8);
			Check(text.contains("Ant 백업 경로") && text.contains("삭제한 Ant 설정") && text.contains("업무 프로젝트_ant_2"), type);
		}
		count += 16;
		if (File.separatorChar == '/') {
			Path link = Files.createSymbolicLink(root.resolve("second_ant"), source);
			Project linked = Verified(second);
			Apply.Run(linked, true, false);
			Check(Files.isSymbolicLink(link) && root.resolve("second_ant_1").equals(linked.backupPath), "기존 링크 보존");
			count++;
		}
	}

	private static void RollbackChecks(Path root) throws Exception {
		Fixtures.Create(root);
		Path source = root.resolve("hello");
		Project p = Verified(source);
		String original = p.fingerprint;
		Apply.Run(p, true, false, () -> { throw new IOException("생성 실패"); });
		Check(original.equals(Safe.Snapshot(source, null)) && original.equals(Safe.Snapshot(p.backupPath, null))
				&& p.applied.contains("생성 실패"), p.applied);
		Apply.Run(p, true, false, () -> {}, () -> {
			if (!Files.exists(source.resolve("build.properties"))) {
				throw new IOException("설정 삭제 실패");
			}
		});
		Check(original.equals(Safe.Snapshot(source, null)) && p.applied.contains("설정 삭제 실패"), p.applied);
		try {
			Apply.Run(p, true, false, () -> {}, () -> Thread.currentThread().interrupt());
			throw new AssertionError("전환 취소 누락");
		} catch (java.util.concurrent.CancellationException expected) {
			Check(Thread.interrupted(), "롤백 후 취소 신호 복구");
		}
		Check(original.equals(Safe.Snapshot(source, null)) && p.appliedPath == null,
				"설정 제거 도중 취소 및 복구 " + p.ApplyDetail() + " " + p.reason + " " + Arrays.toString(source.toFile().list()));
		Apply.Run(p, true, false, () -> Write(p.backupPath.resolve("build.xml"), "변경"));
		Check(original.equals(Safe.Snapshot(source, null)) && p.applied.contains("백업 변경"), p.applied);
		Path changed = source.resolve("new.txt");
		Apply.Run(p, true, false, () -> {}, () -> Write(changed, "changed"));
		Check(Files.isRegularFile(changed) && !p.verified && p.applied.contains("변경"), "전환 도중 원본 변경 감지");
		Files.delete(changed);
		Check(original.equals(Safe.Snapshot(source, null)), "변경 감지 후 롤백");
		try (DirectoryStream<Path> files = Files.newDirectoryStream(root, ".AmazingAnt-*")) {
			Check(!files.iterator().hasNext(), "실패 및 취소 후 임시 폴더 정리");
		}
		count += 7;
	}

	private static void EclipseSettings(Path root) throws Exception {
		Path source = root.resolve("example"), settings = source.resolve(".settings");
		Fixtures.SourceJar(source);
		Write(source.resolve(".classpath"), "<classpath/>");
		Write(source.resolve(".project"), "<projectDescription/>");
		Path prefs = Write(settings.resolve("team/compiler.prefs"), "encoding=UTF-8\n");
		Files.createDirectory(settings.resolve("empty"));
		Write(source.resolve(".settings.bak/keep"), "keep");
		Write(source.resolve(".idea/misc.xml"), "keep");
		String original = Safe.Snapshot(source, null);
		Project p = Verified(source);
		Check(p.eclipseFiles.equals(new LinkedHashSet<>(Arrays.asList(".classpath", ".project", ".settings"))), p.eclipseFiles);
		Reject(() -> Apply.Write(source, p));
		Path copy = root.resolve("copy");
		Safe.Snapshot(source, copy);
		Apply.Write(copy, p);
		Check(p.eclipseFiles.stream().noneMatch(name -> Files.exists(copy.resolve(name))) && original.equals(Safe.Snapshot(source, null)),
				"검증용 Gradle 사본에서만 Eclipse 설정 제거");
		Apply.Run(p, true, false, () -> {}, () -> {
			if (Files.notExists(settings)) {
				throw new IOException("Eclipse 설정 이동 후 실패");
			}
		});
		Check(p.applied.contains("설정 이동 후 실패") && original.equals(Safe.Snapshot(source, null))
				&& original.equals(Safe.Snapshot(p.backupPath, null)), p.ApplyDetail());
		try {
			Apply.Run(p, true, false, () -> {}, () -> {
				if (Files.notExists(settings)) {
					Thread.currentThread().interrupt();
				}
			});
			throw new AssertionError("Eclipse 설정 제거 후 취소 누락");
		} catch (java.util.concurrent.CancellationException expected) {
			Check(Thread.interrupted(), "Eclipse 설정 복구 후 취소 신호 복원");
		}
		Check(original.equals(Safe.Snapshot(source, null)) && Files.isDirectory(settings.resolve("empty")), "설정과 빈 폴더 복원");
		// 백업 후 IDE가 설정을 다시 저장한 경우 사용자 변경을 덮어쓰지 않고 전환 보류
		Apply.Run(p, true, false, () -> Write(prefs, "changed"));
		Check(!p.Ready() && Arrays.equals(Safe.Read(prefs), Bytes("changed")) && original.equals(Safe.Snapshot(p.backupPath, null))
				&& Files.exists(source.resolve("build.xml")) && !Files.exists(source.resolve("build.gradle")), p.ApplyDetail());
		try (DirectoryStream<Path> files = Files.newDirectoryStream(root, ".AmazingAnt-*")) {
			Check(!files.iterator().hasNext(), "Eclipse 설정 복구 후 임시 폴더 정리");
		}
		Path scm = Write(settings.resolve(".svn/entries"), "keep");
		Project protectedSettings = AntAnalyzer.Analyze(source, "");
		Check(protectedSettings.Analyzed() && !protectedSettings.eclipseFiles.contains(".settings")
				&& Files.exists(scm), "설정 내부의 형상관리 정보 보호");
		Files.delete(scm);
		Files.delete(scm.getParent());
		Files.delete(source.resolve(".classpath"));
		Project.Options options = new Project.Options();
		options.mode = Project.Mode.SKIP;
		Project skip = AntAnalyzer.Analyze(source, "");
		new Builds(options, s -> {}).Verify(skip);
		Apply.Run(skip, true, false);
		Check(source.equals(skip.appliedPath) && skip.fingerprint.equals(Safe.Snapshot(skip.backupPath, null))
				&& !Files.exists(settings) && !Files.exists(source.resolve(".project")) && Files.exists(source.resolve(".idea/misc.xml"))
				&& Files.exists(source.resolve(".settings.bak/keep")), "검증 생략 및 .classpath 없는 프로젝트 전환");
		count += 9;
	}

	private static void LaunchSettings(Path root) throws Exception {
		Path source = root.resolve("app");
		Fixtures.SourceJar(source);
		String xml = "<launchConfiguration type='org.eclipse.jdt.launching.localJavaApplication'>"
				+ "<stringAttribute key='org.eclipse.jdt.launching.MAIN_TYPE' value='Version'/>"
				+ "<stringAttribute key='org.eclipse.jdt.launching.PROJECT_ATTR' value='app'/>"
				+ "<stringAttribute key='org.eclipse.jdt.launching.PROGRAM_ARGUMENTS' value='\"\" \"one two\" last'/>"
				+ "</launchConfiguration>";
		Path launch = Write(source.resolve("configs/Demo.launch"), xml);
		Write(source.resolve("Demo.launch"), xml);
		Write(source.resolve(".settings/Test.launch"), xml);
		Write(source.resolve("child/pom.xml"), "<project/>");
		Write(source.resolve("child/Child.launch"), "keep");
		Write(source.resolve(".factorypath"), "<factorypath><factorypathentry kind='PLUGIN' enabled='false' id='skip'/></factorypath>");
		Project p = Verified(source);
		Check(p.script.contains("runDemo_2") && p.script.contains("runTest") && p.script.contains("args('', 'one two', 'last')")
				&& !p.script.contains("annotationProcessor") && !p.launch.Summary().contains("one two"), p.script);
		Check(p.eclipseFiles.contains("configs/Demo.launch") && !p.eclipseFiles.contains(".settings/Test.launch")
				&& !p.eclipseFiles.contains("child/Child.launch"), p.eclipseFiles);
		// 마지막 실행 설정을 옮긴 후 중단하더라도 앞에서 이동한 모든 설정을 복원
		String before = p.fingerprint;
		Apply.Run(p, false, false, () -> {}, () -> {
			if (Files.notExists(launch)) {
				throw new IOException("실행 설정 이동 후 실패");
			}
		});
		Check(p.applied.contains("실행 설정 이동 후 실패") && before.equals(Safe.Snapshot(source, null))
				&& before.equals(Safe.Snapshot(p.backupPath, null)), p.ApplyDetail());
		try {
			Apply.Run(p, false, false, () -> {}, () -> {
				if (Files.notExists(launch)) {
					Thread.currentThread().interrupt();
				}
			});
			throw new AssertionError("실행 설정 제거 후 취소 누락");
		} catch (java.util.concurrent.CancellationException expected) {
			Check(Thread.interrupted() && before.equals(Safe.Snapshot(source, null)), "실행 설정 복원");
		}
		Write(launch, xml + "\n");
		Apply.Run(p, false, false);
		Check(!p.Ready() && Files.exists(launch) && Files.exists(source.resolve(".factorypath")), p.ApplyDetail());
		count += 5;
		for (String invalid : Arrays.asList("<!DOCTYPE launchConfiguration>" + xml, xml.replace("localJavaApplication", "remoteJavaApplication"),
				xml.replace("value='app'", "value='child'"), xml.replace("one two", "--password=privateValue"),
				xml.replace("PROGRAM_ARGUMENTS", "VM_ARGUMENTS").replace("\"\" \"one two\" last", "-javaagent:outside.jar"),
				xml.replace("PROGRAM_ARGUMENTS", "WORKING_DIRECTORY").replace("\"\" \"one two\" last", "../outside"),
				xml.replace("PROGRAM_ARGUMENTS", "CLASSPATH"))) {
			Write(launch, invalid);
			Project blocked = AntAnalyzer.Analyze(source, "");
			Check(!blocked.Analyzed() && blocked.script.isEmpty() && !blocked.Summary().contains("privateValue")
					&& blocked.review.toString().contains("Demo.launch"), blocked.review);
			count++;
		}
	}

	private static void FactorySettings(Path root) throws Exception {
		Path source = root.resolve("app");
		Fixtures.SourceJar(source);
		Write(source.resolve(".project"), "<projectDescription><name>ProjectName</name></projectDescription>");
		Path jar = Fixtures.Processor(source.resolve("tools"));
		String xml = "<factorypath><factorypathentry kind='WKSPJAR' enabled='true' runInBatchMode='true'"
				+ " id='/ProjectName/tools/generator.jar'/></factorypath>";
		Path factory = Write(source.resolve(".factorypath"), xml);
		Path prefs = Write(source.resolve(".settings/org.eclipse.jdt.apt.core.prefs"), "org.eclipse.jdt.apt.aptEnabled=false\n");
		Project disabled = AntAnalyzer.Analyze(source, "");
		Check(disabled.Analyzed() && disabled.factory.jars.isEmpty() && disabled.Approved(), disabled.review);
		Write(prefs, "org.eclipse.jdt.apt.processorOptions/demoFlag=ok\n");
		Project p = AntAnalyzer.Analyze(source, "");
		Check(p.Analyzed() && p.factory.jars.contains("tools/generator.jar") && p.factory.Summary().contains("fixture.Generator")
				&& p.script.contains("options.incremental = false") && p.script.contains("-AdemoFlag=ok")
				&& !p.eclipse.NeedsApproval() && !p.Approved(), p.Summary());
		Project.Options options = new Project.Options();
		options.mode = Project.Mode.SKIP;
		try (Builds builds = new Builds(options, s -> {})) {
			builds.Verify(p, q -> true, q -> true, q -> false);
			Check(!p.Ready() && !p.factoryApproved && !p.skipped && p.reason.contains("미승인"), p.reason);
			builds.Verify(p, q -> true, q -> true, q -> true);
			Check(p.Ready() && p.skipped && p.factoryApproved && !p.verified, p.reason);
			Write(factory, xml + "\n");
			Apply.Run(p, true, false);
			Check(!p.Ready() && Files.exists(factory) && Files.exists(jar), p.ApplyDetail());
		}
		Path cp = Write(source.resolve(".classpath"), "<classpath><classpathentry kind='lib' path='tools/generator.jar'/></classpath>");
		Project both = AntAnalyzer.Analyze(source, "");
		Check(both.Analyzed() && both.eclipse.NeedsApproval() && both.script.contains("implementation files('tools/generator.jar')")
				&& both.script.contains("annotationProcessor files('tools/generator.jar')") && both.libraries.size() == 1, both.Summary());
		Files.delete(cp);
		Write(prefs, "org.eclipse.jdt.apt.processorOptions/accessToken=privateValue\n");
		Project sensitive = AntAnalyzer.Analyze(source, "");
		Check(!sensitive.Analyzed() && sensitive.script.isEmpty() && !sensitive.Summary().contains("privateValue"), sensitive.review);
		Files.delete(prefs);
		Library(source.resolve("tools/ordinary.jar"), "1");
		Write(source.resolve("tools/corrupt.jar"), "broken");
		Jar(source.resolve("tools/incomplete.jar"), Collections.singletonMap(Archive.PROCESSOR, Bytes("example.Missing")), false);
		count += 7;
		for (String invalid : Arrays.asList("<!DOCTYPE factorypath>" + xml, xml.replace("WKSPJAR", "PLUGIN"), xml.replace("WKSPJAR", "VARJAR"),
				xml.replace("tools/", "../"), xml.replace("generator.jar", "ordinary.jar"), xml.replace("generator.jar", "missing.jar"),
				xml.replace("generator.jar", "corrupt.jar"), xml.replace("generator.jar", "incomplete.jar"))) {
			Write(factory, invalid);
			Project blocked = AntAnalyzer.Analyze(source, "");
			new Builds(options, s -> {}).Verify(blocked);
			Check(!blocked.Analyzed() && !blocked.Ready() && blocked.script.isEmpty() && Files.exists(factory), blocked.review);
			count++;
		}
	}

	private static void SourceRollback(Path root) throws Exception {
		Path source = root.resolve("example");
		Fixtures.SourceJar(source);
		Path first = Fixtures.Legacy(source.resolve("src/Legacy.java"), "MS949");
		Path other = Write(source.resolve("src/demo/Helper.java"), "\ufeffpackage demo; public class Helper {}\r\n");
		Project p = AntAnalyzer.Analyze(source, "jar");
		Project.Options options = new Project.Options();
		options.mode = Project.Mode.SKIP;
		try (Builds builds = new Builds(options, line -> {})) {
			builds.Verify(p, project -> true);
		}
		Check(p.Ready() && p.charset.changes.size() == 2, p.reason);
		String original = p.fingerprint;
		String hash = Safe.Hash(first);
		Apply.Run(p, true, false, () -> {}, () -> {
			Check(!hash.equals(Safe.Hash(first)) && !new String(Safe.Read(other), StandardCharsets.UTF_8).startsWith("\ufeff"),
					"두 소스 교체 후 오류 재현");
			throw new IOException("소스 교체 후 실패");
		});
		Check(p.applied.contains("소스 교체 후 실패") && original.equals(Safe.Snapshot(source, null))
				&& original.equals(Safe.Snapshot(root.resolve("example_ant"), null)), p.ApplyDetail());
		try {
			Apply.Run(p, true, false, () -> {}, () -> Thread.currentThread().interrupt());
			throw new AssertionError("소스 변경 후 취소 누락");
		} catch (java.util.concurrent.CancellationException expected) {
			Check(Thread.interrupted(), "취소 신호 복원");
		}
		Check(original.equals(Safe.Snapshot(source, null)) && original.equals(Safe.Snapshot(root.resolve("example_ant_1"), null)),
				"취소 후 소스 및 설정 복구");
		// 두 번째 파일이 적용 도중 바뀌면 첫 번째 파일은 복원하고 외부 편집은 보존
		Apply.Run(p, true, false, () -> Write(other, "concurrent"));
		Check(p.applied.contains("변경") && hash.equals(Safe.Hash(first)) && Arrays.equals(Safe.Read(other), Bytes("concurrent"))
				&& Files.exists(source.resolve("build.xml")) && !Files.exists(source.resolve("build.gradle"))
				&& !Files.exists(source.resolve("settings.gradle")), p.ApplyDetail());
		try (DirectoryStream<Path> files = Files.newDirectoryStream(root, ".AmazingAnt-*")) {
			Check(!files.iterator().hasNext(), "롤백 임시 파일 정리");
		}
		count += 7;
	}

	private static Project ApprovedLibrary(Path root) throws IOException {
		Project p = AntAnalyzer.Analyze(root, "jar");
		Project.Options options = new Project.Options();
		options.mode = Project.Mode.SKIP;
		try (Builds builds = new Builds(options, line -> {})) {
			builds.Verify(p, project -> true, project -> true);
		}
		Check(p.Ready() && p.eclipse.copies.containsKey("lib/support.jar"), p.Summary() + p.reason);
		return p;
	}

	private static void LibraryRollback(Path root) throws Exception {
		Path source = root.resolve("example"), lib = source.resolve("lib"), jar = lib.resolve("support.jar");
		Path external = Library(root.resolve("external/support.jar"), "1.0");
		Fixtures.SourceJar(source);
		Fixtures.Legacy(source.resolve("src/Legacy.java"), "MS949");
		Write(source.resolve(".classpath"), "<classpath><classpathentry kind='lib' path='"
				+ external.toString().replace(File.separatorChar, '/') + "'/></classpath>");
		String hash = Safe.Hash(external), original = Safe.Snapshot(source, null);
		Project p = ApprovedLibrary(source);
		Apply.Run(p, true, false, () -> {}, () -> {
			Check(hash.equals(Safe.Hash(jar)) && original.equals(Safe.Snapshot(p.backupPath, null)), "외부 JAR 복사 전 원본 백업");
			throw new IOException("외부 JAR 복사 후 실패");
		});
		Check(p.applied.contains("복사 후 실패") && original.equals(Safe.Snapshot(source, null))
				&& hash.equals(Safe.Hash(external)), p.ApplyDetail());
		try {
			Apply.Run(p, true, false, () -> {}, () -> Thread.currentThread().interrupt());
			throw new AssertionError("외부 JAR 복사 후 취소 누락");
		} catch (java.util.concurrent.CancellationException expected) {
			Check(Thread.interrupted(), "JAR 복사 취소 신호 복원");
		}
		Check(original.equals(Safe.Snapshot(source, null)) && !Files.exists(lib), "취소 후 신규 lib 제거 및 소스 복구");
		count += 4;

		if (File.separatorChar == '/') {
			Path other = Files.createDirectory(root.resolve("other"));
			Apply.Run(p, true, false, () -> Files.createSymbolicLink(lib, other));
			Check(Files.isSymbolicLink(lib) && !Files.exists(other.resolve("support.jar")), "적용 도중 lib 링크 변경 차단");
			Files.delete(lib);
			count++;
		}
		// 적용 도중 같은 이름의 파일을 다른 작업이 만들거나 편집하면 해당 파일을 유지
		Apply.Run(p, true, false, () -> Write(jar, "keep"));
		Check(p.appliedPath == null && Arrays.equals(Safe.Read(jar), Bytes("keep")), "기존 JAR 덮어쓰기 차단");
		Files.delete(jar);
		Files.delete(lib);
		Apply.Run(p, true, false, () -> {}, () -> Write(jar, "changed"));
		Check(p.appliedPath == null && Arrays.equals(Safe.Read(jar), Bytes("changed")), "편집한 JAR 보존");
		Files.delete(jar);
		Files.delete(lib);
		Path extra = lib.resolve("keep.txt");
		Apply.Run(p, true, false, () -> {}, () -> Write(extra, "keep"));
		Check(!p.Ready() && !Files.exists(jar) && Arrays.equals(Safe.Read(extra), Bytes("keep")), "신규 lib 내부 파일 추가 감지");
		count += 3;

		String existing = Safe.Snapshot(source, null);
		Project stale = ApprovedLibrary(source);
		Library(external, "2.0");
		Apply.Run(stale, true, false);
		Check(!stale.Ready() && stale.backupPath == null && existing.equals(Safe.Snapshot(source, null)), "적용 전 외부 JAR 변경");
		Project copying = ApprovedLibrary(source);
		Apply.Run(copying, true, false, () -> Library(external, "3.0"));
		Check(!copying.Ready() && existing.equals(Safe.Snapshot(source, null)), "백업 후 외부 JAR 변경");
		Project changed = ApprovedLibrary(source);
		Apply.Run(changed, true, false, () -> {}, () -> Library(external, "4.0"));
		Check(!changed.Ready() && existing.equals(Safe.Snapshot(source, null)), "복사 후 외부 JAR 변경 및 기존 lib 유지");
		try (DirectoryStream<Path> files = Files.newDirectoryStream(root, ".AmazingAnt-*")) {
			Check(!files.iterator().hasNext(), "외부 JAR 롤백 임시 폴더 정리");
		}
		count += 4;
	}

	private static void SharedChecks(Path root) throws Exception {
		Fixtures.Create(root);
		Path source = root.resolve("hello"), xml = source.resolve("build.xml");
		Write(xml, new String(Safe.Read(xml), StandardCharsets.UTF_8).replace("<copy todir=",
				"<copy file='build.properties' todir='build/classes'/><copy todir="));
		Project p = Verified(source);
		Check(!p.antFiles.contains("build.properties"), "JAR 리소스 겸용 설정 유지");
		Apply.Run(p, true, false);
		Check(Files.isRegularFile(source.resolve("build.properties")) && !Files.exists(xml), p.ApplyDetail());
		count += 2;
	}

	private static void Settings(Path root) throws Exception {
		Path file = root.resolve("설정/settings.properties");
		UserSettings settings = new UserSettings(file);
		Project.Options options = new Project.Options();
		settings.Load(options);
		Check(!options.strict && !Files.exists(file), "설정 기본값");
		Write(file, "bundled=" + !BundledTools.INCLUDED + "\nant=기존 Ant\ngradle=기존 Gradle\nnanum=false\nfontSize=18\n");
		settings.Load(options);
		Check(options.ant.equals(BundledTools.INCLUDED ? "" : "기존 Ant")
				&& options.gradle.equals(BundledTools.INCLUDED ? "" : "기존 Gradle"), "이전 버전의 도구 경로 처리");
		options.jdk = "C:\\빌드 도구\\jdk 8";
		options.ant = "C:\\빌드 도구\\ant";
		options.gradle = "C:\\빌드 도구\\gradle";
		options.target = "한글=빌드";
		options.mode = Project.Mode.SKIP;
		options.strict = true;
		options.timeout = 90;
		options.encodings.put(SourceEncoding.Key(root), "MS949");
		settings.Save(options, "프로젝트");
		UserSettings saved = new UserSettings(file);
		Project.Options copy = new Project.Options();
		saved.Load(copy);
		Check(copy.jdk.equals(options.jdk) && copy.ant.equals(BundledTools.INCLUDED ? "" : options.ant)
				&& copy.gradle.equals(BundledTools.INCLUDED ? "" : options.gradle)
				&& copy.target.equals(options.target) && copy.mode == options.mode && copy.timeout == 90
				&& copy.strict
				&& copy.encodings.equals(options.encodings) && saved.ProjectFolder().equals("프로젝트"), "한글 및 경로 설정 복원");
		String stored = new String(Safe.Read(file), StandardCharsets.UTF_8);
		Check(!stored.contains("bundled=") && (!BundledTools.INCLUDED ||
				stored.contains("ant=기존 Ant") && stored.contains("gradle=기존 Gradle")), "공통 설정에 비내장판 경로 유지");
		Check(!stored.contains("nanum=") && !stored.contains("fontSize="), "이전 글꼴 설정 저장 제외");
		Write(file, "mode=EXISTING\nreference=old\n");
		settings.Load(options);
		Check(options.mode == Project.Mode.BUILD && options.encodings.isEmpty(), "이전 검증 설정에서 검증 생략 방지");
		Write(file, "timeout=0\nmode=INVALID\nbundled=invalid\n");
		Project.Options defaults = new Project.Options();
		settings.Load(defaults);
		Check(defaults.timeout == 300 && defaults.mode == Project.Mode.BUILD, "설정 범위 검증");
		Write(file, "jdk=\\uInvalid");
		Reject(() -> settings.Load(new Project.Options()));
		count += 7;
	}

	private static void Tools(Path temp) throws Exception {
		Path home = temp.resolve("jdk");
		Write(home.resolve("release"), "JAVA_VERSION=\"1.8.0_462\"");
		Check("8.14.9".equals(BundledTools.Version(home)), "JDK 8 도구 선택");
		Write(home.resolve("release"), "JAVA_VERSION=\"25.0.1\"");
		Check("9.9.3".equals(BundledTools.Version(home)), "JDK 25 도구 선택");
		Path archive = Jar(temp.resolve("tools.zip"), Collections.singletonMap("dist/lib/test.jar", Bytes("test")), false);
		byte[] bytes = Safe.Read(archive);
		Reject(() -> BundledTools.Extract(new ByteArrayInputStream(bytes), temp.resolve("bad-hash"), "dist/", "invalid"));
		BundledTools.Extract(new ByteArrayInputStream(bytes), temp.resolve("valid"), "dist/", Safe.Hash(archive));
		Check(Files.exists(temp.resolve("valid/lib/test.jar")), "내장 도구 추출");
		Jar(archive, Collections.singletonMap("dist/lib/../../escape", Bytes("test")), false);
		Reject(() -> BundledTools.Extract(new ByteArrayInputStream(Safe.Read(archive)), temp.resolve("bad-path"), "dist/", Safe.Hash(archive)));
		Check(!Files.exists(temp.resolve("escape")), "내장 도구 경로 순회");
		count += 4;
	}

	private static void DockIcon() throws IOException {
		BufferedImage icon = ImageIO.read(Appearance.class.getResource("amazing-dock.png"));
		int size = icon.getWidth(), inset = size / 10, center = size / 2;
		Check(size == icon.getHeight() && icon.getColorModel().hasAlpha(), "Dock 아이콘 크기 및 투명도");
		for (int x : new int[]{inset, size - inset - 1}) {
			// 같은 여백에서 모서리는 투명하고 상하좌우 테두리는 보여야 함
			Check((icon.getRGB(x, center) >>> 24) >= 253 && (icon.getRGB(center, x) >>> 24) >= 253, "Dock 아이콘 테두리");
			for (int y : new int[]{inset, size - inset - 1}) {
				Check((icon.getRGB(x, y) >>> 24) == 0, "Dock 아이콘 모서리");
			}
		}
		Check((icon.getRGB(center, center) >>> 24) >= 253, "Dock 아이콘 중앙");
		count++;
	}

	public static void main(String[] args) throws Exception {
		Path temp = Files.createTempDirectory("AmazingAnt-unit-").toRealPath();
		try {
			Compare(temp.resolve("files"));
			SourceJars(temp.resolve("source-jars"));
			SourceRollback(temp.resolve("source-rollback"));
			LibraryRollback(temp.resolve("library-rollback"));
			Projects(temp.resolve("projects"));
			JarInputs(temp.resolve("jar-inputs"));
			Encodings(temp.resolve("encoding"));
			Safety(temp.resolve("safety"));
			BackupChecks(temp.resolve("backup"));
			RollbackChecks(temp.resolve("rollback"));
			EclipseSettings(temp.resolve("eclipse-settings"));
			LaunchSettings(temp.resolve("launch"));
			FactorySettings(temp.resolve("factory"));
			ScmChecks.Run(temp.resolve("scm"));
			CleanChecks.Run(temp.resolve("clean"));
			DependencyChecks.Run(temp.resolve("dependencies"));
			JunitChecks.Run(temp.resolve("junit"));
			ForceChecks.Run(temp.resolve("force"));
			IdeChecks.Run(temp.resolve("ide"));
			IdeChecks.Guidance(temp.resolve("guidance"));
			SharedChecks(temp.resolve("shared"));
			Settings(temp.resolve("preferences"));
			Tools(temp.resolve("tools"));
			DockIcon();
			System.out.println("기존 단위 검사 " + count + "건 및 추가 호환성 검사 통과");
		} finally {
			Safe.RemoveTree(temp);
		}
	}
}
