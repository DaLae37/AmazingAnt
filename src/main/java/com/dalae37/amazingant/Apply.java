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

	// Gradle도 실제 전환 후와 동일하게 Ant 설정을 제거한 임시 사본에서 검증
	static void Write(Path dir, Project p) throws IOException {
		for (String file : p.antFiles) {
			Files.delete(Safe.Local(dir, file));
		}
		Files.write(dir.resolve("build.gradle"), p.script.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
		Files.write(dir.resolve("settings.gradle"), p.settings.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
	}

	static void Run(Project p, boolean confirmed, boolean strict) {
		Run(p, confirmed, strict, () -> {});
	}

	static void Run(Project p, boolean confirmed, boolean strict, Step afterFirst) {
		Run(p, confirmed, strict, afterFirst, () -> {});
	}

	static void CheckSource(Project p, String snapshot) throws IOException {
		if (!p.verifiedFingerprint.equals(snapshot)
				|| p.existing && !p.referenceHash.equals(Safe.Hash(p.reference))) {
			p.verified = false;
			p.verifiedFingerprint = "";
			p.reason = "검증 후 원본 또는 기존 JAR 변경. 재분석 필요";
			throw new IOException(p.reason);
		}
	}

	static void Run(Project p, boolean confirmed, boolean strict, Step afterFirst, Step afterRemoval) {
		if ("적용 완료".equals(p.applied)) {
			return;
		}
		if (!p.checked || !p.Evaluate(strict)) {
			p.applied = Project.NEEDS_VERIFICATION;
			return;
		}
		if (p.existing && !confirmed) {
			p.applied = "보류 (기존 Ant JAR 확인 필요)";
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
			// 백업이 완성되기 전에는 현재 프로젝트에 파일을 생성하거나 삭제하지 않음
			p.backupPath = AntBackup.Create(p);
			CheckSource(p, Safe.Snapshot(p.root, null));
			Create(p.root.resolve("build.gradle"), p.script, created);
			afterFirst.Run();
			Create(p.root.resolve("settings.gradle"), p.settings, created);
			CheckCreated(created);

			// 설정 파일을 임시로 옮겨 두고 전환 중 실패하거나 취소한 경우 원래 위치로 복구
			staging = Files.createTempDirectory(p.root.getParent(), ".AmazingAnt-settings-");
			for (String name : p.antFiles) {
				Safe.Check();
				Path source = Safe.Local(p.root, name);
				if (!p.root.equals(p.root.toRealPath()) || !Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
					throw new IOException("Ant 설정 경로 변경 " + name);
				}
				Path file = Files.move(source, staging.resolve(String.valueOf(moved.size())));
				moved.put(source, file);
				afterRemoval.Run();
			}
			if (!p.verifiedFingerprint.equals(Safe.Snapshot(p.backupPath, null))) {
				throw new IOException("적용 도중 Ant 백업 변경");
			}
			CheckSource(p, Safe.Snapshot(p.root, null, created.keySet(), moved));
			CheckCreated(created);
			Safe.Check();
			p.appliedPath = p.root;
			p.applied = "적용 완료";
		} catch (IOException | RuntimeException e) {
			// Windows JDK 8에서 취소 신호가 남아 있으면 롤백 대상 파일을 읽을 때 채널이 닫힘
			interrupted = Thread.interrupted() || e instanceof ClosedByInterruptException;
			boolean cancelled = interrupted || e instanceof CancellationException;
			p.applied = "적용 보류 " + (cancelled ? "작업 취소" : Safe.Error(e));
			for (Map.Entry<Path, Path> entry : moved.entrySet()) {
				try {
					Path path = entry.getKey();
					if (!path.getParent().equals(path.getParent().toRealPath())) {
						throw new IOException("복구 경로 변경");
					}
					Files.move(entry.getValue(), path);
				} catch (IOException | RuntimeException failure) {
					p.applied += " / Ant 설정 복구 확인 필요 " + entry.getValue() + " → " + entry.getKey();
				}
			}
			// 롤백 시 이번 작업에서 생성한 파일이라도 다른 작업에서 수정하거나 교체한 경우에는 유지
			for (Map.Entry<Path, Created> entry : created.entrySet()) {
				Path file = entry.getKey();
				try {
					if (entry.getValue().Unchanged(file)) {
						Files.delete(file);
					} else {
						p.applied += " / 파일 소유 확인 필요 " + file;
					}
				} catch (IOException | RuntimeException failure) {
					p.applied += " / 롤백 확인 필요 " + Safe.Error(failure);
				}
			}
			if (cancelled) {
				throw new CancellationException(p.applied);
			}
		} finally {
			if (staging != null) {
				try {
					// 복구 중 경합이 발생했다면 원본 설정이 남은 임시 폴더를 보존
					if (p.appliedPath != null) {
						for (Path file : moved.values()) {
							Files.delete(file);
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
				throw new IOException("생성 도중 Gradle 설정 변경 " + entry.getKey());
			}
		}
	}

	private static final class Created {
		final BasicFileAttributes attributes;
		final byte[] data;
		boolean complete;

		Created(Path file, byte[] data) throws IOException {
			attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			this.data = data;
		}

		boolean Unchanged(Path file) throws IOException {
			BasicFileAttributes now = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			if (!now.isRegularFile() || !Objects.equals(attributes.fileKey(), now.fileKey())
					|| !attributes.creationTime().equals(now.creationTime()) || now.size() > data.length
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
