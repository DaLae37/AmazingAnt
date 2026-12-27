package com.dalae37.amazingant;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.regex.*;

final class AntBackup {
	private static final Pattern NAME = Pattern.compile("(.+)_ant(?:_[0-9]+)?");

	// 상위 폴더를 다시 분석할 때 백업까지 전환하지 않도록 원래 프로젝트와 함께 확인
	static boolean IsBackup(Path dir) {
		Matcher match = NAME.matcher(dir.getFileName().toString());
		if (!match.matches()) {
			return false;
		}
		Path root = dir.resolveSibling(match.group(1));
		return Files.isRegularFile(root.resolve("build.xml"))
				|| Files.isRegularFile(root.resolve("build.gradle")) && Files.isRegularFile(root.resolve("settings.gradle"));
	}

	// build.xml에 선언된 이름 대신 실제 프로젝트 폴더명 사용
	static Path Name(Project p, int number) {
		return p.root.resolveSibling(p.root.getFileName() + "_ant" + (number == 0 ? "" : "_" + number));
	}

	static Path Next(Project p) {
		for (int i = 0; ; i++) {
			Safe.Check();
			Path target = Name(p, i);
			if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
				return target;
			}
		}
	}

	static Path Create(Project p) throws IOException {
		Path parent = p.root.getParent();
		for (Path path = p.root; path.getFileName() != null; path = path.getParent()) {
			if (Safe.Skip(path)) {
				throw new IOException("보호 경로 내부에서 전환할 수 없습니다. " + path);
			}
		}
		if (!p.root.equals(p.root.toRealPath())) {
			throw new IOException("원본 경로 변경");
		}
		Safe.Check();
		Path temp = Files.createTempDirectory(parent, ".AmazingAnt-backup-");
		BasicFileAttributes created = null;
		try {
			created = Files.readAttributes(temp, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			// Snapshot은 실제로 복사된 파일을 읽어 검증 당시의 내용과 비교
			Apply.CheckSource(p, Safe.Snapshot(p.root, temp));
			if (!SameDirectory(temp, created)) {
				throw new IOException("Ant 백업 내용 확인 실패");
			}
			// 검사 직후 다른 작업이 같은 이름을 확보한 경우에도 기존 백업은 유지
			while (true) {
				Path target = Next(p);
				try {
					return Files.move(temp, target);
				} catch (FileAlreadyExistsException ignored) {
					// 다음 번호로 재시도
				}
			}
		} catch (IOException | RuntimeException e) {
			boolean interrupted = Thread.interrupted();
			try {
				if (created == null || !SameDirectory(temp, created)) {
					throw new IOException("임시 경로 변경");
				}
				Safe.RemoveTree(temp);
			} catch (IOException | RuntimeException cleanup) {
				throw new IOException(Safe.Error(e) + " / 임시 폴더 정리 확인 필요 " + temp, e);
			} finally {
				if (interrupted) {
					Thread.currentThread().interrupt();
				}
			}
			throw e;
		}
	}

	private static boolean SameDirectory(Path path, BasicFileAttributes created) throws IOException {
		BasicFileAttributes current = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		// 일부 Windows 파일 시스템은 fileKey를 제공하지 않아 생성 시각으로 확인
		return current.isDirectory() && path.equals(path.toRealPath()) && (created.fileKey() == null
				? created.creationTime().equals(current.creationTime()) : created.fileKey().equals(current.fileKey()));
	}
}
