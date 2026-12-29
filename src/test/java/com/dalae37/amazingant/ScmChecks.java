package com.dalae37.amazingant;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.CancellationException;

import static com.dalae37.amazingant.IntegrationChecks.Check;
import static com.dalae37.amazingant.UnitChecks.Write;

final class ScmChecks {
	private static Project Prepare(Path root) throws IOException {
		Project p = AntAnalyzer.Analyze(root, "");
		Project.Options options = new Project.Options();
		options.mode = Project.Mode.SKIP;
		new Builds(options, s -> {}).Verify(p);
		Check(p.Ready() && p.skipped, p.Summary());
		return p;
	}

	static void Run(Path root) throws Exception {
		Path source = root.resolve("example"), settings = source.resolve(".settings");
		Fixtures.SourceJar(source);
		Path svn = Write(settings.resolve(".svn/entries"), "svn");
		Path git = Write(settings.resolve("team/.git"), "gitdir: keep");
		Path cache = Write(settings.resolve("team/.gradle/cache"), "cache");
		Write(settings.resolve(".svn/hidden.launch"), "보호 폴더 안의 실행 설정은 분석하지 않음");
		Path prefs = Write(settings.resolve("team/compiler.prefs"), "encoding=UTF-8");
		Path nested = Write(settings.resolve("other/nested/ide.prefs"), "ide");
		Path empty = Files.createDirectory(nested.getParent().resolve("empty"));
		BasicFileAttributes before = Files.readAttributes(settings, BasicFileAttributes.class);
		Project p = Prepare(source);
		Check(p.eclipseFiles.equals(new HashSet<>(Arrays.asList(".settings/team/compiler.prefs", ".settings/other")))
				&& p.Summary().contains(".settings/.svn"), p.eclipseFiles);
		Path copy = root.resolve("copy");
		Safe.Snapshot(source, copy);
		Apply.Write(copy, p);
		Check(Files.notExists(copy.resolve(".settings/.svn")) && Files.notExists(copy.resolve(".settings/team/.git"))
				&& Files.notExists(copy.resolve(".settings/team/compiler.prefs")) && Files.notExists(copy.resolve(".settings/other")),
				"빌드 사본에서 형상관리 정보 제외 및 일반 설정 제거");

		Apply.Run(p, true, false, () -> {}, () -> {
			if (Files.notExists(prefs) && Files.notExists(nested)) {
				Check(Files.exists(svn) && Files.exists(git), "설정 이동 중에도 형상관리 경로 유지");
				throw new IOException("설정 이동 중 오류");
			}
		});
		Check(p.applied.contains("설정 이동 중 오류") && p.fingerprint.equals(Safe.Snapshot(source, null)) && Files.isDirectory(empty),
				p.ApplyDetail());
		try {
			Apply.Run(p, true, false, () -> {}, () -> {
				if (Files.notExists(prefs) && Files.notExists(nested)) {
					Thread.currentThread().interrupt();
				}
			});
			throw new AssertionError("설정 제거 도중 취소 누락");
		} catch (CancellationException expected) {
			Check(Thread.interrupted() && p.fingerprint.equals(Safe.Snapshot(source, null)) && Files.exists(svn), "취소 후 설정 복구");
		}
		// 검증 후 SVN에서 내용을 갱신해도 메타데이터를 읽어 비교하거나 덮어쓰지 않음
		Write(svn, "updated");
		String hash = Safe.Hash(svn);
		Apply.Run(p, true, false);
		Check(source.equals(p.appliedPath) && p.fingerprint.equals(Safe.Snapshot(p.backupPath, null)) && Files.exists(git)
				&& Files.exists(cache) && hash.equals(Safe.Hash(svn)) && Files.notExists(prefs) && Files.notExists(settings.resolve("other"))
				&& Objects.equals(before.fileKey(), Files.readAttributes(settings, BasicFileAttributes.class).fileKey()), p.ApplyDetail());
		Check(Files.notExists(p.backupPath.resolve(".settings/.svn")) && Files.notExists(p.backupPath.resolve(".settings/team/.git"))
				&& Files.notExists(p.backupPath.resolve(".settings/team/.gradle")), "백업에는 형상관리 정보와 캐시 제외");

		Path other = root.resolve("race");
		Fixtures.SourceJar(other);
		Path config = Write(other.resolve(".settings/team/prefs"), "original");
		Path marker = other.resolve(".settings/team/.svn/entries");
		Project race = Prepare(other);
		Apply.Run(race, true, false, () -> Write(marker, "keep"));
		Check(!race.Ready() && Files.exists(marker) && Files.exists(config) && race.fingerprint.equals(Safe.Snapshot(other, null))
				&& Files.notExists(other.resolve("build.gradle")), "적용 도중 새로 생긴 보호 폴더 유지 및 설정 복구");
		Project retry = Prepare(other);
		Apply.Run(retry, true, false);
		Check(other.equals(retry.appliedPath) && Files.exists(marker) && Files.notExists(config), retry.ApplyDetail());
		try (DirectoryStream<Path> files = Files.newDirectoryStream(root, ".AmazingAnt-*")) {
			Check(!files.iterator().hasNext(), "전환 및 복구 후 임시 폴더 정리");
		}
	}
}
