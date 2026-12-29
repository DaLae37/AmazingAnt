package com.dalae37.amazingant;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.*;
import java.security.*;
import java.util.*;
import java.util.jar.*;
import java.util.zip.*;

final class Archive {
	static final String PROCESSOR = "META-INF/services/javax.annotation.processing.Processor";
	static final String PLUGIN = "META-INF/services/com.sun.source.util.Plugin";
	static final String LEGACY = "META-INF/services/com.sun.mirror.apt.AnnotationProcessorFactory";
	final Map<String, Set<String>> services = new LinkedHashMap<>();

	static final class Entry {
		String hash, version = "", textHash, encoding;
		long time;
		int method;
		// 독립 JAR 비교에는 빌드 설정이 없어 UTF-8을 먼저 확인하고 MS949로 재시도
		void Source(byte[] data) {
			Charset charset = StandardCharsets.UTF_8;
			String text = SourceEncoding.Decode(data, charset);
			boolean bom = data.length >= 3 && data[0] == (byte)0xef && data[1] == (byte)0xbb && data[2] == (byte)0xbf;
			if (text == null && !bom) {
				charset = Charset.forName("MS949");
				text = SourceEncoding.Decode(data, charset);
			}
			if (text == null || text.indexOf('\0') >= 0 || !Arrays.equals(data, text.getBytes(charset))) {
				return;
			}
			encoding = bom ? "UTF-8 BOM" : charset.equals(StandardCharsets.UTF_8) ? "UTF-8" : "MS949";
			if (encoding.equals("MS949") && text.equals(SourceEncoding.Decode(data, Charset.forName("EUC-KR")))) {
				encoding = "MS949 / EUC-KR 호환";
			}
			// BOM 외에는 공백, 주석, 줄바꿈을 포함해 문자 그대로 비교
			String content = bom ? text.substring(1) : text;
			textHash = Safe.Hex(Safe.Digest().digest(content.getBytes(StandardCharsets.UTF_8)));
		}

		public String toString() {
			return hash + (version.isEmpty() ? "" : " (Major.Minor " + version + ")");
		}
	}

	String hash;
	final Map<String, Entry> files = new LinkedHashMap<>();
	final Map<String, String> manifest = new TreeMap<>(), tools = new TreeMap<>();
	final Map<String, byte[]> metadata = new LinkedHashMap<>();
	final List<String> order = new ArrayList<>();

	private void Attributes(String prefix, Attributes attributes) {
		attributes.forEach((name, value) -> {
			String key = name.toString().toLowerCase(Locale.ROOT);
			Map<String, String> target = prefix.isEmpty() && (key.equals("ant-version") || key.equals("created-by")
					|| key.equals("built-by") || key.equals("build-jdk") || key.equals("build-jdk-spec")) ? tools : manifest;
			target.put(prefix + key, value.toString());
		});
	}

	static Archive Read(Path file, boolean library) throws IOException {
		return Read(file, library, false);
	}

	static Archive Read(Path file, boolean library, boolean compareSources) throws IOException {
		if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 512L * Safe.MB) {
			throw new IOException("JAR 경로 또는 크기 확인 필요 " + file);
		}
		Archive archive = new Archive();
		archive.hash = Safe.Hash(file);
		long total = 0, metaSize = 0;
		Set<String> names = new HashSet<>();
		try (ZipFile zip = new ZipFile(file.toFile())) {
			if (zip.size() > 50000 || zip.size() == 0) {
				throw new IOException("비정상 JAR 항목 수");
			}
			byte[] buffer = new byte[32768];
			Enumeration<? extends ZipEntry> entries = zip.entries();
			while (entries.hasMoreElements()) {
				Safe.Check();
				ZipEntry item = entries.nextElement();
				String name = item.getName();
				long size = item.getSize();
				if (name.length() > 2048 || name.startsWith("/") || name.contains("\\") || name.contains(":")
						|| Arrays.asList(name.split("/")).contains("..") || !names.add(name)
						|| size < 0 || size > 128L * Safe.MB || (total += size) > 1024L * Safe.MB
						|| size > 1024L * Math.max(1L, item.getCompressedSize()) || item.isDirectory() && size != 0) {
					throw new IOException("비정상 압축 항목 또는 용량 제한 초과");
				}
				archive.order.add(name);
				if (item.isDirectory()) {
					// 디렉터리 항목을 별도로 저장하지 않는 빌드 도구도 있어 파일 비교에서 제외
					continue;
				}
				boolean manifest = name.equalsIgnoreCase("META-INF/MANIFEST.MF");
				boolean service = library && (name.equals(PROCESSOR) || name.equals(PLUGIN) || name.equals(LEGACY));
				boolean pom = library && (name.endsWith("/pom.properties") || name.endsWith("/pom.xml")
						|| name.equals("pom.xml") || name.equals("pom.properties"));
				if ((service || pom || manifest) && (size > 2 * Safe.MB || (metaSize += size) > 8 * Safe.MB)) {
					throw new IOException("JAR 메타데이터 제한 초과");
				}
				ByteArrayOutputStream meta = service || pom || manifest ? new ByteArrayOutputStream() : null;
				byte[] source = compareSources && name.endsWith(".java") && size <= SourceEncoding.LIMIT ? new byte[(int)size] : null;
				byte[] header = new byte[8];
				MessageDigest digest = Safe.Digest();
				CRC32 crc = new CRC32();
				int count = 0;
				try (InputStream in = zip.getInputStream(item)) {
					int n;
					while ((n = in.read(buffer)) != -1) {
						Safe.Check();
						// 압축 파일에 기록된 크기보다 실제로 풀리는 데이터가 많으면 즉시 중단
						if (count + n > size) {
							throw new IOException("압축 해제 크기 오류");
						}
						if (count < 8) {
							System.arraycopy(buffer, 0, header, count, Math.min(8 - count, n));
						}
						if (source != null) {
							System.arraycopy(buffer, 0, source, count, n);
						}
						count += n;
						digest.update(buffer, 0, n);
						crc.update(buffer, 0, n);
						if (meta != null) {
							meta.write(buffer, 0, n);
						}
					}
				}
				if (count != size || crc.getValue() != item.getCrc()) {
					throw new IOException("JAR CRC 또는 길이 오류 " + name);
				}
				Entry entry = new Entry();
				entry.hash = Safe.Hex(digest.digest());
				if (source != null) {
					entry.Source(source);
				}
				entry.time = item.getTime();
				entry.method = item.getMethod();
				if (name.endsWith(".class")) {
					try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(header))) {
						if (count < 8 || in.readInt() != 0xcafebabe) {
							throw new IOException("클래스 헤더 오류 " + name);
						}
						int minor = in.readUnsignedShort();
						entry.version = in.readUnsignedShort() + "." + minor;
					}
				}
				archive.files.put(name, entry);
				if (manifest) {
					if (!name.equals("META-INF/MANIFEST.MF")) {
						throw new IOException("비표준 Manifest 경로 " + name);
					}
					Manifest mf = new Manifest(new ByteArrayInputStream(meta.toByteArray()));
					archive.Attributes("", mf.getMainAttributes());
					mf.getEntries().forEach((key, attrs) -> archive.Attributes(key + " / ", attrs));
				} else if (service) {
					// 분석할 때 클래스는 로딩하지 않고 서비스 파일에 등록된 컴파일러 확장 이름만 확인
					Set<String> providers = new LinkedHashSet<>();
					String text = SourceEncoding.Decode(meta.toByteArray(), StandardCharsets.UTF_8);
					if (text == null || text.matches("(?s).*[\\p{Cntrl}&&[^\\t\\r\\n]].*")) {
						throw new IOException("컴파일러 확장 등록 파일의 UTF-8 인코딩 확인 필요  " + name);
					}
					for (String line : text.split("\\r\\n?|\\n")) {
						String provider = line.split("#", 2)[0].trim();
						if (!provider.isEmpty()) {
							if (provider.length() > 512 || !provider.matches("\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*(?:\\.\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*)*")) {
								throw new IOException("컴파일러 확장 등록 형식 확인 필요  " + name);
							}
							providers.add(provider);
						}
					}
					if (providers.size() > 512) {
						throw new IOException("컴파일러 확장 등록 항목 확인 필요  " + name);
					}
					if (!providers.isEmpty()) {
						archive.services.put(name, providers);
					}
				} else if (pom) {
					archive.metadata.put(name, meta.toByteArray());
				}
			}
		} catch (IllegalArgumentException e) {
			throw new IOException("JAR 구조 또는 인코딩 오류", e);
		}
		return archive;
	}
}
