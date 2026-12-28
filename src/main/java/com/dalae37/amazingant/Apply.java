package com.dalae37.amazingant;

import java.io.*;
import java.nio.channels.ClosedByInterruptException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.CancellationException;

final class Apply {
	interface Step {
		void Run() throws IOException;
	}

	// Gradle도 실제 전환 후와 동일하게 Ant와 Eclipse 설정을 제거한 임시 사본에서 검증
	static void Write(Path dir, Project p) throws IOException {
		if (!dir.equals(dir.toRealPath()) || dir.startsWith(p.root) || p.root.startsWith(dir)) {
			throw new IOException("원본 프로젝트에서는 빌드 설정 제거 불가");
		}
		for (String file : p.antFiles) {
			Files.delete(Safe.Local(dir, file));
		}
		for (String file : p.eclipseFiles) {
			Safe.RemoveTree(Safe.Local(dir, file));
		}
		Files.write(dir.resolve("build.gradle"), p.script.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
		Files.write(dir.resolve("settings.gradle"), p.settings.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
	}

	static void Run(Project p, boolean skipConfirmed, boolean strict) {
		Run(p, skipConfirmed, strict, () -> {});
	}

	static void Run(Project p, boolean skipConfirmed, boolean strict, Step afterFirst) {
		Run(p, skipConfirmed, strict, afterFirst, () -> {});
	}

	static void CheckSource(Project p, String snapshot) throws IOException {
		if (!p.verifiedFingerprint.equals(snapshot)) {
			Changed(p, "변환 후 원본 변경. 재분석 필요");
			throw new IOException(p.reason);
		}
	}

	private static void Changed(Project p, String reason) {
		p.skipped = false;
		p.verified = false;
		p.verifiedFingerprint = "";
		p.reason = reason;
	}

	// 외부 JAR은 프로젝트 백업에 포함되지 않아 원본을 별도로 확인
	private static void CheckExternal(Project p) throws IOException {
		try {
			p.eclipse.Check();
		} catch (IOException e) {
			Changed(p, Safe.Error(e));
			throw e;
		}
	}

	private static void CopyLibraries(Project p, Path staging, Map<Path, Created> created) throws IOException {
		if (p.eclipse.copies.isEmpty()) {
			return;
		}
		Path lib = Safe.Local(p.root, "lib");
		if (!p.root.equals(p.root.toRealPath())) {
			throw new IOException("프로젝트 경로 변경");
		}
		if (Files.notExists(lib, LinkOption.NOFOLLOW_LINKS)) {
			Files.createDirectory(lib);
			created.put(lib, new Created(lib));
		}
		// 모든 JAR은 임시 폴더에서 복사와 해시 확인을 끝낸 후 기존 파일을 덮어쓰지 않고 이동
		for (String name : p.eclipse.copies.keySet()) {
			Safe.Check();
			Path next = staging.resolve("library");
			try {
				p.eclipse.Copy(name, next);
				Safe.Check();
				Path target = Safe.Local(p.root, name);
				if (!lib.equals(target.getParent()) || !lib.equals(lib.toRealPath())
						|| !Files.isDirectory(lib, LinkOption.NOFOLLOW_LINKS)) {
					throw new IOException("라이브러리 복사 경로 변경 " + name);
				}
				Files.move(next, target);
				created.put(target, new Created(target, p.eclipse.hashes.get(name)));
			} catch (IOException e) {
				// 복사 중 외부 JAR이 바뀌었다면 재분석 전까지 다시 적용하지 않음
				CheckExternal(p);
				throw e;
			} finally {
				Files.deleteIfExists(next);
			}
		}
	}

	// 원본을 덮어쓰지 않고 변환본을 완성한 후 교체. 기존 파일은 전환 완료 시까지 보관
	private static void Convert(Project p, Path staging, Map<Path, Path> moved, Map<Path, Created> created) throws IOException {
		for (Map.Entry<String, SourceEncoding.Change> entry : p.charset.changes.entrySet()) {
			Safe.Check();
			Path source = Safe.Local(p.root, entry.getKey());
			if (!source.getParent().equals(source.getParent().toRealPath()) || !Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
				throw new IOException("소스 경로 변경 " + source);
			}
			SourceEncoding.Change change = entry.getValue();
			byte[] data = p.charset.Converted(source, change);
			Path next = Files.copy(source, staging.resolve("converted"), LinkOption.NOFOLLOW_LINKS);
			try {
				Files.write(next, data, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
				if (!change.after.equals(Safe.Hash(next))) {
					throw new IOException("소스 변환 결과 확인 실패 " + source);
				}
				Path original = Files.move(source, staging.resolve(String.valueOf(moved.size())));
				moved.put(source, original);
				if (!change.before.equals(Safe.Hash(original)) || !source.getParent().equals(source.getParent().toRealPath())) {
					throw new IOException("적용 도중 소스 변경 " + source);
				}
				Files.move(next, source);
				// Windows에서 같은 이름의 이전 파일 생성 시각을 이어받을 수 있어 이동 후 속성을 기록
				created.put(source, new Created(source, change.after));
			} finally {
				Files.deleteIfExists(next);
			}
		}
	}

	static void Run(Project p, boolean skipConfirmed, boolean strict, Step afterFirst, Step afterRemoval) {
		if ("적용 완료".equals(p.applied)) {
			return;
		}
		if (!p.checked || (!p.skipped && !p.Evaluate(strict)) || !p.Ready()) {
			p.applied = Project.NEEDS_VERIFICATION;
			return;
		}
		if (p.skipped && !skipConfirmed) {
			p.applied = "보류 (검증 없이 적용 확인 필요)";
			return;
		}
		Map<Path, Created> created = new LinkedHashMap<>();
		Map<Path, Path> moved = new LinkedHashMap<>();
		Path staging = null;
		boolean interrupted = false;
		try {
			for (String name : Arrays.asList("build.gradle", "settings.gradle", "build.gradle.kts", "settings.gradle.kts",
					"build.gradle.dcl", "settings.gradle.dcl")) {
				if (Files.exists(p.root.resolve(name), LinkOption.NOFOLLOW_LINKS)) {
					throw new IOException("기존 파일 유지 " + name);
				}
			}
			if (!p.antFiles.contains("build.xml") || p.script.isEmpty() || p.settings.isEmpty()) {
				throw new IOException("전환할 빌드 설정 확인 필요");
			}
			CheckExternal(p);
			// 백업이 완성되기 전에는 현재 프로젝트에 파일을 생성하거나 삭제하지 않음
			p.backupPath = AntBackup.Create(p);
			CheckSource(p, Safe.Snapshot(p.root, null));
			Create(p.root.resolve("build.gradle"), p.script, created);
			afterFirst.Run();
			Create(p.root.resolve("settings.gradle"), p.settings, created);
			CheckCreated(created);

			// 설정 파일을 임시로 옮겨 두고 전환 중 실패하거나 취소한 경우 원래 위치로 복구
			staging = Files.createTempDirectory(p.root.getParent(), ".AmazingAnt-settings-");
			CopyLibraries(p, staging, created);
			Convert(p, staging, moved, created);
			Set<String> settings = new LinkedHashSet<>(p.antFiles);
			settings.addAll(p.eclipseFiles);
			for (String name : settings) {
				Safe.Check();
				Path source = Safe.Local(p.root, name);
				// .settings는 빈 폴더도 복구할 수 있도록 디렉터리 전체를 한 번에 이동
				boolean directory = name.equals(".settings") && p.eclipseFiles.contains(name);
				if (!source.equals(source.toRealPath()) || !(directory ? Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)
						: Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS))) {
					throw new IOException("설정 경로 변경 " + name);
				}
				Path file = Files.move(source, staging.resolve(String.valueOf(moved.size())));
				moved.put(source, file);
				afterRemoval.Run();
			}
			if (!p.verifiedFingerprint.equals(Safe.Snapshot(p.backupPath, null))) {
				throw new IOException("적용 도중 Ant 백업 변경");
			}
			CheckSource(p, Safe.Snapshot(p.root, null, created.keySet(), moved));
			CheckExternal(p);
			CheckCreated(created);
			Safe.Check();
			p.appliedPath = p.root;
			p.applied = "적용 완료";
		} catch (IOException | RuntimeException e) {
			// Windows JDK 8에서 취소 신호가 남아 있으면 롤백 대상 파일을 읽을 때 채널이 닫힘
			interrupted = Thread.interrupted() || e instanceof ClosedByInterruptException;
			boolean cancelled = interrupted || e instanceof CancellationException;
			p.applied = "적용 보류 " + (cancelled ? "작업 취소" : Safe.Error(e));
			// 롤백 시 이번 작업에서 생성한 파일이라도 다른 작업에서 수정하거나 교체한 경우에는 유지
			// 새 lib 폴더는 복사한 JAR을 모두 제거한 후 비어 있을 때만 삭제
			List<Map.Entry<Path, Created>> rollback = new ArrayList<>(created.entrySet());
			Collections.reverse(rollback);
			for (Map.Entry<Path, Created> entry : rollback) {
				Path file = entry.getKey();
				try {
					if (entry.getValue().Unchanged(file)) {
						Files.delete(file);
					} else {
						p.applied += " / 파일 소유 확인 필요 " + file;
					}
				} catch (DirectoryNotEmptyException kept) {
					p.applied += " / 추가 파일이 있는 폴더 유지 " + file;
				} catch (IOException | RuntimeException failure) {
					p.applied += " / 롤백 확인 필요 " + Safe.Error(failure);
				}
			}
			// 변환본을 먼저 제거해야 같은 경로로 기존 소스를 복구할 수 있음
			for (Map.Entry<Path, Path> entry : moved.entrySet()) {
				try {
					Path path = entry.getKey();
					if (!path.getParent().equals(path.getParent().toRealPath())) {
						throw new IOException("복구 경로 변경");
					}
					Files.move(entry.getValue(), path);
				} catch (IOException | RuntimeException failure) {
					p.applied += " / 원본 복구 확인 필요 " + entry.getValue() + " → " + entry.getKey();
				}
			}
			if (cancelled) {
				throw new CancellationException(p.applied);
			}
		} finally {
			if (staging != null) {
				try {
					// 복구 중 경합이 발생했다면 원본이 남은 임시 폴더를 보존
					if (p.appliedPath != null) {
						for (Path file : moved.values()) {
							Safe.RemoveTree(file);
						}
					}
					Files.delete(staging);
				} catch (IOException | RuntimeException failure) {
					p.reason = "임시 폴더 확인 필요 " + staging;
				}
			}
			if (interrupted) {
				Thread.currentThread().interrupt();
			}
		}
	}

	private static void CheckCreated(Map<Path, Created> created) throws IOException {
		for (Map.Entry<Path, Created> entry : created.entrySet()) {
			if (!entry.getValue().Unchanged(entry.getKey())) {
				throw new IOException("생성 도중 파일 변경 " + entry.getKey());
			}
		}
	}

	private static final class Created {
		final BasicFileAttributes attributes;
		final byte[] data;
		final String hash;
		boolean complete;

		Created(Path directory) throws IOException {
			attributes = Files.readAttributes(directory, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			if (!attributes.isDirectory()) {
				throw new IOException("생성한 폴더 변경 " + directory);
			}
			data = null;
			hash = null;
		}

		Created(Path file, byte[] data) throws IOException {
			attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			this.data = data;
			hash = null;
		}

		// 프로젝트의 모든 변환본을 메모리에 유지하지 않도록 소스와 JAR은 해시로 확인
		Created(Path file, String hash) throws IOException {
			attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			data = null;
			this.hash = hash;
		}

		boolean Unchanged(Path file) throws IOException {
			if (!file.getParent().equals(file.getParent().toRealPath())) {
				return false;
			}
			BasicFileAttributes now = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			if (!Objects.equals(attributes.fileKey(), now.fileKey())
					|| !attributes.creationTime().equals(now.creationTime())) {
				return false;
			}
			if (attributes.isDirectory()) {
				return now.isDirectory() && file.equals(file.toRealPath());
			}
			if (!now.isRegularFile()) {
				return false;
			}
			if (hash != null) {
				return hash.equals(Safe.Hash(file));
			}
			if (now.size() > data.length
					|| complete && now.size() != data.length) {
				return false;
			}
			// 일부 Windows 파일 시스템은 fileKey를 제공하지 않음
			try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
				int i = 0, c;
				while ((c = in.read()) != -1) {
					if (i >= data.length || (data[i++] & 255) != c) {
						return false;
					}
				}
				return !complete || i == data.length;
			}
		}
	}

	private static void Create(Path file, String text, Map<Path, Created> created) throws IOException {
		Safe.Check();
		if (!file.getParent().equals(file.getParent().toRealPath())) {
			throw new IOException("적용 경로 변경");
		}
		// 기존 파일 확인 후 다른 작업에서 같은 이름으로 파일을 생성한 경우 덮어쓰기 방지
		try (OutputStream out = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW)) {
			Created item = new Created(file, text.getBytes(StandardCharsets.UTF_8));
			// 쓰기 도중 실패한 파일도 롤백할 수 있도록 생성 직후 등록
			created.put(file, item);
			out.write(item.data);
			item.complete = true;
		}
	}
}
