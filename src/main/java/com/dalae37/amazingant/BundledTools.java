package com.dalae37.amazingant;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.*;

final class BundledTools {
	// 배포 목록은 내장판에만 포함하며 파일명이나 사용자 설정으로 실행 방식을 변경하지 않음
	static final boolean INCLUDED = BundledTools.class.getResource("distributions.properties") != null;

	static String Version(Path jdk) throws IOException {
		Path release = jdk.resolve("release");
		if (!Files.isRegularFile(release) && Files.isRegularFile(jdk.resolve("lib/tools.jar"))) {
			return "8.14.9";
		}
		Properties info = new Properties();
		try (InputStream in = Files.newInputStream(release)) {
			info.load(in);
		}
		String version = info.getProperty("JAVA_VERSION", "").replace("\"", "").replaceFirst("^1\\.", "");
		try {
			int major = Integer.parseInt(version.split("[^0-9]", 2)[0]);
			if (major >= 8) {
				// Gradle 9부터 실행에 JDK 17 이상 필요
				return major < 17 ? "8.14.9" : "9.9.3";
			}
		} catch (NumberFormatException ignored) {
			// 빌드용 JDK를 식별할 수 없는 경우 임의의 배포본으로 실행하지 않음
		}
		throw new IOException("빌드용 JDK 버전 확인 필요");
	}

	private static InputStream Resource(String name) throws IOException {
		InputStream in = BundledTools.class.getResourceAsStream(name);
		if (in == null) {
			throw new IOException("내장 도구 누락  " + name);
		}
		return in;
	}

	static void Prepare(Path home, Path jdk, Consumer<String> log) throws IOException {
		String version = Version(jdk);
		Properties checksums = new Properties();
		try (InputStream in = Resource("distributions.properties")) {
			checksums.load(in);
		}
		log.accept("내장 빌드 도구 준비  Gradle " + version + "  /  Apache Ant " +
				(version.startsWith("8.") ? "1.10.15" : "1.10.17"));
		try (InputStream in = Resource("/tools/gradle-" + version + "-bin.zip")) {
			Extract(in, home, "gradle-" + version + "/", checksums.getProperty(version));
		}
	}

	// 검증이 끝나기 전에는 임시 폴더에 푼 도구를 실행하지 않음
	static void Extract(InputStream source, Path home, String prefix, String checksum) throws IOException {
		MessageDigest hash = Safe.Digest();
		byte[] buffer = new byte[65536];
		try (DigestInputStream data = new DigestInputStream(source, hash);
				ZipInputStream zip = new ZipInputStream(new BufferedInputStream(data, buffer.length))) {
			long total = 0;
			int entries = 0;
			ZipEntry item;
			while ((item = zip.getNextEntry()) != null) {
				Safe.Check();
				String name = item.getName();
				if (++entries > 1500 || !name.startsWith(prefix) || name.length() > 512 || name.contains("\\")) {
					throw new IOException("내장 도구 압축 경로 또는 항목 수 오류");
				}
				String relative = name.substring(prefix.length());
				boolean library = relative.startsWith("lib/") && !item.isDirectory();
				Path file = Safe.Local(home, relative.isEmpty() ? "." : relative);
				if (library) {
					Files.createDirectories(file.getParent());
				}
				try (OutputStream out = library ? Files.newOutputStream(file, StandardOpenOption.CREATE_NEW) : null) {
					int length;
					while ((length = zip.read(buffer)) != -1) {
						Safe.Check();
						if ((total += length) > 256L * Safe.MB) {
							throw new IOException("내장 도구 압축 해제 용량 초과");
						}
						if (out != null) {
							out.write(buffer, 0, length);
						}
					}
				}
			}
			// ZipInputStream이 읽지 않은 중앙 디렉터리까지 전체 배포 파일의 해시 계산
			while (data.read(buffer) != -1) {
				Safe.Check();
			}
			if (!Safe.Hex(hash.digest()).equals(checksum) || !Files.isDirectory(home.resolve("lib"))) {
				throw new IOException("내장 빌드 도구 무결성 확인 실패");
			}
		}
	}
}
