/*
 * Licensed under the GPL License. You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   https://www.gnu.org/licenses/old-licenses/gpl-2.0.html
 *
 * THIS PACKAGE IS PROVIDED "AS IS" AND WITHOUT ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING,
 * WITHOUT LIMITATION, THE IMPLIED WARRANTIES OF MERCHANTIBILITY AND FITNESS FOR A PARTICULAR
 * PURPOSE.
 */
/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.maven.wrapper;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.Authenticator;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.URI;
import java.net.URLConnection;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Downloads and installs a Maven or mvnd distribution: the one place where the wrapper talks to the network.
 * <p>
 * This is a single self-contained source file (Java 8, JDK classes only). It is compiled into
 * {@code maven-wrapper.jar}, and the build also embeds it verbatim into the {@code only-script} {@code mvnw} and
 * {@code mvnw.cmd}, which compile and run it with {@link #main(String[])}. So every wrapper type and every OS
 * downloads with the same proxy, authentication, redirect, checksum and unpack behaviour.
 */
public final class DistributionInstaller {
    /** The verbose. */
    private static final boolean VERBOSE = Boolean.parseBoolean(System.getenv("MVNW_VERBOSE"));

    /** The max redirects. */
    private static final int MAX_REDIRECTS = 10;

    /** The attempts. */
    private static final int ATTEMPTS = 3;

    /** The connect timeout millis. */
    private static final int CONNECT_TIMEOUT_MILLIS = 30_000;

    // generous: virus scanning proxies may hold the response back until they have checked the whole file
    /** The read timeout millis. */
    private static final int READ_TIMEOUT_MILLIS = 300_000;

    /**
     * Instantiates a new distribution installer.
     */
    private DistributionInstaller() {}

    /**
     * Entry point used by the {@code only-script} wrapper.
     *
     * @param args {@code <distributionUrl> <mavenHome> <mvnCmd> <wrapperVersion>
     *     [distributionSha256Sum=<hex>] [distributionSha512Sum=<hex>]}
     */
    public static void main(String[] args) {
        if (args.length < 4) {
            System.err.println("Usage: DistributionInstaller <distributionUrl> <mavenHome> <mvnCmd> <wrapperVersion>"
                    + " [distributionSha256Sum=<hex>] [distributionSha512Sum=<hex>]");
            System.exit(2);
        }
        Map<String, String> checksums = new LinkedHashMap<>();
        for (int i = 4; i < args.length; i++) {
            int eq = args[i].indexOf('=');
            if (eq > 0 && !args[i].substring(eq + 1).trim().isEmpty()) {
                checksums.put(
                        args[i].substring(0, eq), args[i].substring(eq + 1).trim());
            }
        }
        if (System.getProperty("java.net.useSystemProxies") == null) {
            // the OS proxy settings apply too (as they did for PowerShell), after -D properties and proxy env vars
            System.setProperty("java.net.useSystemProxies", "true");
        }
        try {
            // without a scheme it is a local file path, as the scripts resolve relative distributionUrls to
            URI url = args[0].contains("://") || args[0].startsWith("file:")
                    ? URI.create(args[0])
                    : Paths.get(args[0]).toAbsolutePath().toUri();
            install(url, Paths.get(args[1]), args[2], "mvnw/" + args[3], checksums);
        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
            if (VERBOSE) {
                e.printStackTrace();
            }
            System.exit(1);
        }
    }

    /**
     * Downloads the distribution, verifies it, unpacks it and moves the directory holding {@code bin/<mvnCmd>} to
     * {@code mavenHome}. Concurrent installs of the same distribution are safe: the first move wins.
     *
     * @param url the url
     * @param mavenHome the maven home
     * @param mvnCmd the mvn cmd
     * @param userAgent the user agent
     * @param checksums the checksums
     * @throws Exception the exception
     */
    static void install(URI url, Path mavenHome, String mvnCmd, String userAgent, Map<String, String> checksums)
            throws Exception {
        for (String property : checksums.keySet()) {
            checksumAlgorithm(property); // fail before downloading
        }
        if (Files.isDirectory(mavenHome)) {
            return;
        }
        Path parent = mavenHome.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        // temp dir next to the target, so the final move is an atomic rename on the same file system
        Path tmp = Files.createTempDirectory(parent, mavenHome.getFileName() + ".");
        try {
            String path = url.getPath() == null ? "" : url.getPath();
            String name = path.substring(path.lastIndexOf('/') + 1);
            // e.g. a repository manager's .../download?group=...&name=... URL has no useful file name
            Path zip = tmp.resolve(name.isEmpty() ? "distribution.zip" : name);
            download(url, zip, userAgent);
            for (Map.Entry<String, String> checksum : checksums.entrySet()) {
                verifyChecksum(zip, checksum.getKey(), checksum.getValue());
            }
            Path unpacked = tmp.resolve("unpacked");
            unzip(zip, unpacked);
            Path home = findHome(unpacked, mvnCmd);
            makeExecutable(home);
            Files.write(home.resolve("mvnw.url"), redact(url).getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(home, mavenHome, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                if (!Files.isDirectory(mavenHome)) {
                    throw e;
                }
                log("Another process installed " + mavenHome + " meanwhile");
            }
        } finally {
            deleteRecursively(tmp);
        }
    }

    /**
     * Downloads {@code url} to {@code destination} (via a temp file in the same directory).
     * <ul>
     *   <li>Proxy: {@code -Dhttp(s).proxyHost}, else the first active proxy of {@code ~/.m2/settings.xml}, else
     *   {@code https_proxy}/{@code HTTPS_PROXY}/{@code http_proxy} and {@code no_proxy}/{@code NO_PROXY}, else the
     *   JDK default proxy selector.</li>
     *   <li>Proxy auth: from {@code settings.xml} (not encrypted), else {@code user:pass@} in the proxy env var, else
     *   {@code -Dhttps.proxyUser}/{@code -Dhttp.proxyUser}; Basic is also enabled for HTTPS tunnels then.</li>
     *   <li>Server auth: {@code MVNW_USERNAME}/{@code MVNW_PASSWORD}, else {@code user:pass@} in the URL, else the
     *   entry for the host in {@code $NETRC}, {@code ~/.netrc} or (on Windows) {@code ~/_netrc}; sent as Basic up front, and only to the host of the original URL (never to a redirect target on another host).</li>
     * </ul>
     *
     * @param url the url
     * @param destination the destination
     * @param userAgent the user agent
     * @throws IOException the io exception
     */
    public static void download(URI url, Path destination, String userAgent) throws IOException {
        if (!"https".equals(url.getScheme()) && !"file".equals(url.getScheme())) {
            System.err.println("Warning: Using an insecure connection to download " + redact(url)
                    + ". Please consider using HTTPS.");
        }
        url = resolveSnapshot(url, userAgent);
        log("Downloading " + redact(url) + " to " + destination);
        PasswordAuthentication serverAuth = serverCredentials(url);
        configureAuthenticator(url.getHost(), serverAuth);
        for (int attempt = 1; ; attempt++) {
            try {
                downloadOnce(url, destination, userAgent, serverAuth);
                return;
            } catch (IOException e) {
                if (attempt >= ATTEMPTS || !isTransient(e)) {
                    throw e;
                }
                System.err.println("Warning: " + e.getMessage() + ", retrying in " + attempt + "s");
                try {
                    Thread.sleep(1000L * attempt);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /**
     * Resolves {@code .../<version>-SNAPSHOT/<artifactId>-<version>-SNAPSHOT[-<classifier>].<extension>} to the latest
     * timestamped file the {@code maven-metadata.xml} next to it names, as remote repositories only hold those. Other
     * URLs, and snapshots without such metadata (e.g. in a local repository), are returned as they are.
     *
     * @param url the url
     * @param userAgent the user agent
     * @return the uri
     * @throws IOException the io exception
     */
    public static URI resolveSnapshot(URI url, String userAgent) throws IOException {
        String path = url.getPath();
        int slash = path == null ? -1 : path.lastIndexOf('/');
        int dirSlash = slash > 0 ? path.lastIndexOf('/', slash - 1) : -1;
        if (dirSlash < 0 || !path.substring(dirSlash + 1, slash).endsWith("-SNAPSHOT")) {
            return url;
        }
        String version = path.substring(dirSlash + 1, slash);
        String file = path.substring(slash + 1);
        int at = file.indexOf("-" + version);
        int dot = file.indexOf('.', at + 1 + version.length());
        if (at <= 0 || dot < 0) {
            return url; // already timestamped, or not named after the version
        }
        String artifactId = file.substring(0, at);
        String classifier = file.substring(at + 1 + version.length(), dot).replaceFirst("^-", "");
        String extension = file.substring(dot + 1);

        Path metadata = Files.createTempFile("maven-metadata", ".xml");
        try {
            try {
                downloadOnce(url.resolve("maven-metadata.xml"), metadata, userAgent, serverCredentials(url));
            } catch (FileNotFoundException | HttpStatusException e) {
                if (e instanceof HttpStatusException && ((HttpStatusException) e).code != 404) {
                    throw e;
                }
                return url;
            }
            Document doc = parseXml(new String(Files.readAllBytes(metadata), StandardCharsets.UTF_8));
            String value = null;
            NodeList snapshotVersions = doc.getElementsByTagName("snapshotVersion");
            for (int i = 0; i < snapshotVersions.getLength() && value == null; i++) {
                Element snapshotVersion = (Element) snapshotVersions.item(i);
                if (classifier.equals(child(snapshotVersion, "classifier", ""))
                        && extension.equals(child(snapshotVersion, "extension", ""))) {
                    value = child(snapshotVersion, "value", null);
                }
            }
            NodeList snapshots = doc.getElementsByTagName("snapshot");
            if (value == null && snapshots.getLength() > 0) {
                // metadata written before Maven 3 has no snapshotVersions
                Element snapshot = (Element) snapshots.item(0);
                String timestamp = child(snapshot, "timestamp", null);
                String buildNumber = child(snapshot, "buildNumber", null);
                if (timestamp != null && buildNumber != null) {
                    value = version.substring(0, version.length() - "SNAPSHOT".length()) + timestamp + "-"
                            + buildNumber;
                }
            }
            if (value == null) {
                return url;
            }
            URI resolved = url.resolve(
                    artifactId + "-" + value + (classifier.isEmpty() ? "" : "-" + classifier) + "." + extension);
            log("Resolved " + file + " to " + resolved.getPath().substring(slash + 1));
            return resolved;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Cannot read the snapshot metadata of " + redact(url) + ": " + e.getMessage(), e);
        } finally {
            Files.deleteIfExists(metadata);
        }
    }

    /**
     * Parse xml.
     *
     * @param xml the xml
     * @return the document
     * @throws Exception the exception
     */
    private static Document parseXml(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }

    /**
     * Child.
     *
     * @param parent the parent
     * @param name the name
     * @param defaultValue the default value
     * @return the string
     */
    private static String child(Element parent, String name, String defaultValue) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && name.equals(((Element) node).getTagName())) {
                String text = node.getTextContent().trim();
                return text.isEmpty() ? defaultValue : text;
            }
        }
        return defaultValue;
    }

    /** Network trouble and server overload are worth another try; a 404, a 401 or an untrusted TLS peer are not.
     *
     * @param e the e
     * @return true, if successful
     */
    static boolean isTransient(IOException e) {
        if (e instanceof HttpStatusException) {
            int code = ((HttpStatusException) e).code;
            return code >= 500 || code == 429;
        }
        return !(e instanceof SSLHandshakeException) && !(e instanceof FileNotFoundException);
    }

    /**
     * Download once.
     *
     * @param url the url
     * @param destination the destination
     * @param userAgent the user agent
     * @param serverAuth the server auth
     * @throws IOException the io exception
     */
    private static void downloadOnce(URI url, Path destination, String userAgent, PasswordAuthentication serverAuth)
            throws IOException {
        Path temp = destination.resolveSibling(destination.getFileName() + "."
                + Long.toUnsignedString(ThreadLocalRandom.current().nextLong()) + ".tmp");
        URI current = url;
        try {
            for (int redirects = 0; ; redirects++) {
                Proxy proxy = proxyFor(current);
                URLConnection conn = proxy == null
                        ? current.toURL().openConnection()
                        : current.toURL().openConnection(proxy);
                conn.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
                conn.setReadTimeout(READ_TIMEOUT_MILLIS);
                conn.setRequestProperty("User-Agent", userAgent(userAgent));
                if (conn instanceof HttpsURLConnection && sslSocketFactory() != null) {
                    ((HttpsURLConnection) conn).setSSLSocketFactory(sslSocketFactory());
                }
                if (conn instanceof HttpURLConnection) {
                    HttpURLConnection http = (HttpURLConnection) conn;
                    http.setInstanceFollowRedirects(false);
                    if (serverAuth != null && sameHost(url.getHost(), current.getHost())) {
                        String token = serverAuth.getUserName() + ':' + new String(serverAuth.getPassword());
                        http.setRequestProperty(
                                "Authorization",
                                "Basic " + Base64.getEncoder().encodeToString(token.getBytes(StandardCharsets.UTF_8)));
                    }
                    int code = http.getResponseCode();
                    if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                        String location = http.getHeaderField("Location");
                        http.disconnect();
                        if (location == null || redirects >= MAX_REDIRECTS) {
                            throw new HttpStatusException(
                                    code, "Too many or broken redirects downloading " + redact(url));
                        }
                        current = current.resolve(location);
                        log("Redirected to " + redact(current));
                        continue;
                    }
                    if (code != HttpURLConnection.HTTP_OK) {
                        String message = http.getResponseMessage();
                        http.disconnect();
                        throw new HttpStatusException(
                                code, "Failed to download " + redact(current) + ": HTTP " + code + " " + message);
                    }
                }
                try (InputStream in = conn.getInputStream()) {
                    Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
                }
                Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING);
                return;
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * The Class HttpStatusException.
     */
    static final class HttpStatusException extends IOException {
        /** The code. */
        final int code;

        /**
         * Instantiates a new http status exception.
         *
         * @param code the code
         * @param message the message
         */
        HttpStatusException(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    /** The ssl socket factory. */
    private static SSLSocketFactory sslSocketFactory;

    /** The ssl socket factory loaded. */
    private static boolean sslSocketFactoryLoaded;

    /**
     * Trusts what the JDK trusts and, like curl and PowerShell did, what the OS trusts: a company CA that is installed
     * in the OS (as for a TLS inspecting proxy) works without a custom Java trust store. {@code null} when the user
     * configured a Java trust store or the OS one cannot be read: then the JDK default applies.
     *
     * @return the ssl socket factory
     */
    private static synchronized SSLSocketFactory sslSocketFactory() {
        if (!sslSocketFactoryLoaded) {
            sslSocketFactoryLoaded = true;
            if (System.getProperty("javax.net.ssl.trustStore") == null
                    && System.getProperty("javax.net.ssl.trustStoreType") == null) {
                KeyStore os = osTrustStore();
                if (os != null) {
                    try {
                        sslSocketFactory = sslSocketFactory(os);
                    } catch (GeneralSecurityException e) {
                        log("Cannot use the OS trust store: " + e);
                    }
                }
            }
        }
        return sslSocketFactory;
    }

    /** A socket factory trusting the JDK default trust store, and {@code fallback} for what the JDK rejects.
     *
     * @param fallback the fallback
     * @return the ssl socket factory
     * @throws GeneralSecurityException the general security exception
     */
    static SSLSocketFactory sslSocketFactory(KeyStore fallback) throws GeneralSecurityException {
        final X509TrustManager jdk = trustManager(null);
        final X509TrustManager os = trustManager(fallback);
        X509TrustManager both = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                jdk.checkClientTrusted(chain, authType);
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                try {
                    jdk.checkServerTrusted(chain, authType);
                } catch (CertificateException e) {
                    try {
                        os.checkServerTrusted(chain, authType);
                    } catch (CertificateException ignored) {
                        throw e;
                    }
                }
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                List<X509Certificate> issuers = new ArrayList<>(Arrays.asList(jdk.getAcceptedIssuers()));
                issuers.addAll(Arrays.asList(os.getAcceptedIssuers()));
                return issuers.toArray(new X509Certificate[0]);
            }
        };
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[] {both}, null);
        return context.getSocketFactory();
    }

    /**
     * Trust manager.
     *
     * @param keyStore the key store
     * @return the x509 trust manager
     * @throws GeneralSecurityException the general security exception
     */
    private static X509TrustManager trustManager(KeyStore keyStore) throws GeneralSecurityException {
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(keyStore);
        for (TrustManager trustManager : factory.getTrustManagers()) {
            if (trustManager instanceof X509TrustManager) {
                return (X509TrustManager) trustManager;
            }
        }
        throw new KeyStoreException("No X509TrustManager");
    }

    /** The trusted CAs of the OS: Windows certificate store, macOS keychain, or the Linux/BSD CA bundle.
     *
     * @return the key store
     */
    private static KeyStore osTrustStore() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.startsWith("windows")) {
                KeyStore keyStore = KeyStore.getInstance("Windows-ROOT");
                keyStore.load(null, null);
                return keyStore;
            }
            if (os.startsWith("mac")) {
                KeyStore keyStore = KeyStore.getInstance("KeychainStore");
                keyStore.load(null, null);
                return keyStore;
            }
            for (String bundle : new String[] {
                "/etc/ssl/certs/ca-certificates.crt", // Debian, Ubuntu, Alpine, Arch, Fedora
                "/etc/pki/tls/certs/ca-bundle.crt", // RHEL, CentOS
                "/etc/ssl/ca-bundle.pem", // SUSE
                "/etc/ssl/cert.pem" // BSD, Alpine
            }) {
                Path file = Paths.get(bundle);
                if (Files.isReadable(file)) {
                    KeyStore keyStore = KeyStore.getInstance(KeyStore.getDefaultType());
                    keyStore.load(null, null);
                    try (InputStream in = Files.newInputStream(file)) {
                        int i = 0;
                        for (Certificate certificate :
                                CertificateFactory.getInstance("X.509").generateCertificates(in)) {
                            keyStore.setCertificateEntry("os-" + i++, certificate);
                        }
                    }
                    return keyStore;
                }
            }
        } catch (Exception e) {
            log("Cannot read the OS trust store: " + e);
        }
        return null;
    }

    /** Unpacks {@code zip} into {@code dest}, rejecting entries that would land outside of it.
     *
     * @param zip the zip
     * @param dest the dest
     * @throws IOException the io exception
     */
    public static void unzip(Path zip, Path dest) throws IOException {
        byte[] magic = new byte[2];
        try (InputStream in = Files.newInputStream(zip)) {
            if (in.read(magic) != 2 || magic[0] != 'P' || magic[1] != 'K') {
                // e.g. a .tar.gz, or the HTML login page of a repository manager
                throw new ZipException("The downloaded distribution " + zip.getFileName() + " is not a zip file,"
                        + " only zip distributions are supported");
            }
        }
        Path destDir = dest.normalize();
        try (ZipFile zipFile = new ZipFile(zip.toFile())) {
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                Path fileEntry = destDir.resolve(entry.getName()).normalize();
                if (!fileEntry.startsWith(destDir)) {
                    throw new ZipException("Zip includes an invalid entry: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    continue;
                }
                Files.createDirectories(fileEntry.getParent());
                try (InputStream in = zipFile.getInputStream(entry)) {
                    Files.copy(in, fileEntry, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /** Adds execute permission to every file in a {@code bin} directory below {@code home} (zip loses it).
     *
     * @param home the home
     * @throws IOException the io exception
     */
    public static void makeExecutable(Path home) throws IOException {
        if (!home.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            return;
        }
        Files.walkFileTree(home, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path dir = file.getParent();
                if (dir != null && "bin".equals(String.valueOf(dir.getFileName()))) {
                    Set<PosixFilePermission> perms = Files.getPosixFilePermissions(file);
                    perms.add(PosixFilePermission.OWNER_EXECUTE);
                    perms.add(PosixFilePermission.GROUP_EXECUTE);
                    perms.add(PosixFilePermission.OTHERS_EXECUTE);
                    Files.setPosixFilePermissions(file, perms);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** The digest algorithm of a checksum property: {@code distributionSha256Sum} or {@code distributionSha512Sum}.
     *
     * @param property the property
     * @return the string
     */
    static String checksumAlgorithm(String property) {
        if ("distributionSha256Sum".equals(property)) {
            return "SHA-256";
        }
        if ("distributionSha512Sum".equals(property)) {
            return "SHA-512";
        }
        throw new IllegalArgumentException("Unknown checksum property: " + property);
    }

    /**
     * Verify checksum.
     *
     * @param file the file
     * @param property the property
     * @param expected the expected
     * @throws Exception the exception
     */
    static void verifyChecksum(Path file, String property, String expected) throws Exception {
        String algorithm = checksumAlgorithm(property);
        String actual = checksum(file, algorithm);
        if (!actual.equalsIgnoreCase(expected)) {
            throw new IOException("Failed to validate Maven distribution " + algorithm + ", your Maven distribution"
                    + " might be compromised. If you updated your Maven version, you need to update the specified "
                    + property + " property. expected: " + expected + " received: " + actual);
        }
    }

    /** The lowercase hex checksum of {@code file}, e.g. with {@code SHA-512}.
     *
     * @param file the file
     * @param algorithm the algorithm
     * @return the string
     * @throws Exception the exception
     */
    public static String checksum(Path file, String algorithm) throws Exception {
        MessageDigest digest = MessageDigest.getInstance(algorithm);
        byte[] buffer = new byte[8192];
        try (InputStream in = Files.newInputStream(file)) {
            for (int n; (n = in.read(buffer)) != -1; ) {
                digest.update(buffer, 0, n);
            }
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) {
            hex.append(String.format(Locale.ROOT, "%02x", b));
        }
        return hex.toString();
    }

    /**
     * Find home.
     *
     * @param unpacked the unpacked
     * @param mvnCmd the mvn cmd
     * @return the path
     * @throws IOException the io exception
     */
    private static Path findHome(Path unpacked, String mvnCmd) throws IOException {
        if (Files.isRegularFile(unpacked.resolve("bin").resolve(mvnCmd))) {
            return unpacked; // no base directory in the archive
        }
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(unpacked)) {
            for (Path dir : dirs) {
                // the name may differ from the zip name, e.g. for timestamped snapshots
                if (Files.isRegularFile(dir.resolve("bin").resolve(mvnCmd))) {
                    return dir;
                }
            }
        }
        throw new IOException("Could not find Maven distribution directory with bin/" + mvnCmd + " in the archive");
    }

    /**
     * The proxy to use for {@code uri}, or {@code null} for the JDK default selector (which honours
     * {@code -Dhttp(s).proxyHost} with {@code -Dhttp.nonProxyHosts}, and the OS settings with
     * {@code -Djava.net.useSystemProxies=true}).
     *
     * @param uri the uri
     * @return the proxy
     */
    static Proxy proxyFor(URI uri) {
        String scheme = uri.getScheme();
        if (!"http".equals(scheme) && !"https".equals(scheme) || System.getProperty(scheme + ".proxyHost") != null) {
            return null;
        }
        SettingsProxy settings = settingsProxy();
        if (settings != null) {
            return settings.excludes(uri.getHost()) ? Proxy.NO_PROXY : settings.proxy();
        }
        URI proxy = proxyFromEnv(scheme);
        if (proxy == null) {
            return null;
        }
        if (isNoProxy(uri.getHost(), env("no_proxy", "NO_PROXY"))) {
            return Proxy.NO_PROXY;
        }
        boolean socks = proxy.getScheme().startsWith("socks");
        // curl's default proxy port
        int port = proxy.getPort() != -1 ? proxy.getPort() : 1080;
        return new Proxy(socks ? Proxy.Type.SOCKS : Proxy.Type.HTTP, new InetSocketAddress(proxy.getHost(), port));
    }

    /** curl semantics: {@code *} matches all, otherwise an entry matches the host itself and its subdomains.
     *
     * @param host the host
     * @param noProxy the no proxy
     * @return true, if successful
     */
    // shortcut: no CIDR or port entries, add them if someone needs them
    static boolean isNoProxy(String host, String noProxy) {
        if (host == null || noProxy == null) {
            return false;
        }
        String h = host.toLowerCase(Locale.ROOT);
        for (String entry : noProxy.split(",")) {
            String e = entry.trim().toLowerCase(Locale.ROOT);
            while (e.startsWith("*") || e.startsWith(".")) {
                if (e.equals("*")) {
                    return true;
                }
                e = e.substring(1);
            }
            if (!e.isEmpty() && (h.equals(e) || h.endsWith("." + e))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Proxy from env.
     *
     * @param scheme the scheme
     * @return the uri
     */
    private static URI proxyFromEnv(String scheme) {
        // like curl, lowercase only for http_proxy (HTTP_PROXY may be set by a CGI request header: "httpoxy")
        String spec = "https".equals(scheme)
                ? env("https_proxy", "HTTPS_PROXY")
                : "http".equals(scheme) ? env("http_proxy", null) : null;
        if (spec == null) {
            return null;
        }
        URI proxy = URI.create(spec.contains("://") ? spec : "http://" + spec);
        return proxy.getHost() == null ? null : proxy;
    }

    /**
     * Configure authenticator.
     *
     * @param originHost the origin host
     * @param serverAuth the server auth
     */
    private static void configureAuthenticator(final String originHost, final PasswordAuthentication serverAuth) {
        boolean proxyAuth = proxyCredentials(null) != null;
        if (proxyAuth && System.getProperty("jdk.http.auth.tunneling.disabledSchemes") == null) {
            // the JDK disables Basic for HTTPS proxy tunnels by default; a configured proxy user means it is wanted
            System.setProperty("jdk.http.auth.tunneling.disabledSchemes", "");
        }
        if (!proxyAuth && serverAuth == null) {
            return;
        }
        Authenticator.setDefault(new Authenticator() {
            // the JDK asks again after a rejection (up to 20 times): answer once, so a wrong password
            // cannot lock the account
            /** The proxy asked. */
            private boolean proxyAsked;

            /** The server asked. */
            private boolean serverAsked;

            @Override
            protected synchronized PasswordAuthentication getPasswordAuthentication() {
                if (getRequestorType() == RequestorType.PROXY) {
                    boolean first = !proxyAsked;
                    proxyAsked = true;
                    return first ? proxyCredentials(getRequestingHost()) : null;
                }
                boolean first = !serverAsked;
                serverAsked = true;
                return first && sameHost(originHost, getRequestingHost()) ? serverAuth : null;
            }
        });
    }

    /** Proxy credentials for {@code proxyHost}, or the first configured ones when {@code proxyHost} is null.
     *
     * @param proxyHost the proxy host
     * @return the password authentication
     */
    private static PasswordAuthentication proxyCredentials(String proxyHost) {
        SettingsProxy settings = settingsProxy();
        if (settings != null
                && settings.username != null
                && (proxyHost == null || sameHost(settings.host, proxyHost))) {
            return new PasswordAuthentication(settings.username, settings.password.toCharArray());
        }
        for (String scheme : new String[] {"https", "http"}) {
            URI proxy = proxyFromEnv(scheme);
            if (proxy != null
                    && proxy.getRawUserInfo() != null
                    && (proxyHost == null || sameHost(proxy.getHost(), proxyHost))) {
                return credentials(proxy.getRawUserInfo());
            }
        }
        for (String scheme : new String[] {"https", "http"}) {
            String user = System.getProperty(scheme + ".proxyUser");
            if (user != null) {
                String password = System.getProperty(scheme + ".proxyPassword", "");
                return new PasswordAuthentication(user, password.toCharArray());
            }
        }
        return null;
    }

    /** The settings proxy. */
    private static SettingsProxy settingsProxy;

    /** The settings proxy loaded. */
    private static boolean settingsProxyLoaded;

    /** The first active proxy of {@code ~/.m2/settings.xml}, as Maven itself uses it, or null.
     *
     * @return the settings proxy
     */
    private static synchronized SettingsProxy settingsProxy() {
        if (!settingsProxyLoaded) {
            settingsProxyLoaded = true;
            Path settings = Paths.get(System.getProperty("user.home"), ".m2", "settings.xml");
            if (Files.isRegularFile(settings)) {
                try {
                    settingsProxy = SettingsProxy.read(settings);
                } catch (Exception e) {
                    System.err.println("Warning: Cannot read the proxy from " + settings + ": " + e.getMessage());
                }
            }
        }
        return settingsProxy;
    }

    /** A {@code <proxy>} of a Maven {@code settings.xml}. */
    static final class SettingsProxy {
        /** The protocol. */
        final String protocol;
        /** The host. */
        final String host;
        /** The port. */
        final int port;
        /** The username. */
        final String username;
        /** The password. */
        final String password;
        /** The non proxy hosts. */
        final String nonProxyHosts;

        /**
         * Instantiates a new settings proxy.
         *
         * @param protocol the protocol
         * @param host the host
         * @param port the port
         * @param username the username
         * @param password the password
         * @param nonProxyHosts the non proxy hosts
         */
        SettingsProxy(String protocol, String host, int port, String username, String password, String nonProxyHosts) {
            this.protocol = protocol;
            this.host = host;
            this.port = port;
            this.username = username;
            this.password = password;
            this.nonProxyHosts = nonProxyHosts;
        }

        /**
         * Read.
         *
         * @param settingsXml the settings xml
         * @return the settings proxy
         * @throws Exception the exception
         */
        static SettingsProxy read(Path settingsXml) throws Exception {
            String xml = interpolate(new String(Files.readAllBytes(settingsXml), StandardCharsets.UTF_8));
            Document doc = parseXml(xml);
            NodeList proxies = doc.getElementsByTagName("proxy");
            for (int i = 0; i < proxies.getLength(); i++) {
                Element proxy = (Element) proxies.item(i);
                String host = child(proxy, "host", null);
                if (host == null || "false".equalsIgnoreCase(child(proxy, "active", "true"))) {
                    continue;
                }
                String username = child(proxy, "username", null);
                String password = child(proxy, "password", "");
                // Maven 3 style {...}, optionally with text around it; Maven 4 style {[name=...]...}
                if (password.matches("(?s).*(?<!\\\\)\\{.*\\}.*")) {
                    System.err.println("Warning: The encrypted proxy password in " + settingsXml + " is not supported"
                            + " by the wrapper, the proxy is used without credentials. Set them in the https_proxy"
                            + " environment variable or in -Dhttps.proxyUser/-Dhttps.proxyPassword instead.");
                    username = null;
                }
                return new SettingsProxy(
                        child(proxy, "protocol", "http"),
                        host,
                        Integer.parseInt(child(proxy, "port", "8080")),
                        username,
                        password,
                        child(proxy, "nonProxyHosts", null));
            }
            return null;
        }

        /**
         * Proxy.
         *
         * @return the proxy
         */
        Proxy proxy() {
            boolean socks = protocol.toLowerCase(Locale.ROOT).startsWith("socks");
            return new Proxy(socks ? Proxy.Type.SOCKS : Proxy.Type.HTTP, new InetSocketAddress(host, port));
        }

        /** Maven semantics: {@code |} or {@code ,} separated host names with {@code *} wildcards.
         *
         * @param targetHost the target host
         * @return true, if successful
         */
        boolean excludes(String targetHost) {
            if (nonProxyHosts == null || targetHost == null) {
                return false;
            }
            for (String pattern : nonProxyHosts.split("[|,]")) {
                String regex = ("\\Q" + pattern.trim() + "\\E").replace("*", "\\E.*\\Q");
                if (!pattern.trim().isEmpty()
                        && Pattern.compile(regex, Pattern.CASE_INSENSITIVE)
                                .matcher(targetHost)
                                .matches()) {
                    return true;
                }
            }
            return false;
        }

        /** Like Maven: {@code ${env.NAME}} from the environment, {@code ${name}} from the system properties.
         *
         * @param xml the xml
         * @return the string
         */
        private static String interpolate(String xml) {
            Matcher m = Pattern.compile("\\$\\{([^}]+)}").matcher(xml);
            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                String key = m.group(1);
                String value = key.startsWith("env.") ? System.getenv(key.substring(4)) : System.getProperty(key);
                String text = value == null
                        ? m.group()
                        : value.replace("&", "&amp;")
                                .replace("<", "&lt;")
                                .replace(">", "&gt;")
                                .replace("\"", "&quot;")
                                .replace("'", "&apos;");
                m.appendReplacement(sb, Matcher.quoteReplacement(text));
            }
            return m.appendTail(sb).toString();
        }
    }

    /**
     * Server credentials.
     *
     * @param url the url
     * @return the password authentication
     */
    private static PasswordAuthentication serverCredentials(URI url) {
        String user = System.getenv("MVNW_USERNAME");
        String password = System.getenv("MVNW_PASSWORD");
        if (user != null && !user.isEmpty() && password != null && !password.isEmpty()) {
            return new PasswordAuthentication(user, password.toCharArray());
        }
        if (url.getRawUserInfo() != null) {
            return credentials(url.getRawUserInfo());
        }
        String netrc = env("NETRC", null);
        if (netrc != null) {
            return netrc(Paths.get(netrc), url.getHost());
        }
        Path home = Paths.get(System.getProperty("user.home"));
        Path file = home.resolve(".netrc");
        if (!Files.isRegularFile(file) && File.separatorChar == '\\') {
            file = home.resolve("_netrc");
        }
        return netrc(file, url.getHost());
    }

    /**
     * The {@code login}/{@code password} of the {@code machine} entry for {@code host} in a netrc file, else of its
     * {@code default} entry, else {@code null}; also {@code null} if the file cannot be read.
     *
     * @param file the file
     * @param host the host
     * @return the password authentication
     */
    static PasswordAuthentication netrc(Path file, String host) {
        if (host == null || !Files.isRegularFile(file)) {
            return null;
        }
        List<String> tokens = new ArrayList<>();
        try {
            boolean inMacro = false;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (inMacro) {
                    inMacro = !line.trim().isEmpty(); // a macro body ends at the first empty line
                    continue;
                }
                int before = tokens.size();
                netrcTokens(line, tokens);
                inMacro = tokens.size() - before >= 2 && "macdef".equals(tokens.get(tokens.size() - 2));
            }
        } catch (IOException e) {
            System.err.println("Warning: cannot read " + file + ": " + e.getMessage());
            return null;
        }
        PasswordAuthentication fallback = null;
        for (int i = 0; i < tokens.size(); ) {
            String token = tokens.get(i++);
            boolean machine = "machine".equals(token);
            if (!machine && !"default".equals(token)) {
                continue;
            }
            boolean matches = !machine || (i < tokens.size() && host.equalsIgnoreCase(tokens.get(i++)));
            String login = null;
            String password = null;
            while (i + 1 < tokens.size() && !"machine".equals(tokens.get(i)) && !"default".equals(tokens.get(i))) {
                String key = tokens.get(i++);
                if ("login".equals(key)) {
                    login = tokens.get(i++);
                } else if ("password".equals(key)) {
                    password = tokens.get(i++);
                } else if ("account".equals(key) || "macdef".equals(key)) {
                    i++;
                }
            }
            if (matches && login != null && password != null) {
                PasswordAuthentication auth = new PasswordAuthentication(login, password.toCharArray());
                if (machine) {
                    return auth;
                }
                fallback = auth;
            }
        }
        return fallback;
    }

    /**
     * Splits a netrc line into tokens like curl: separated by whitespace, a {@code #} starts a comment, and a token in
     * double quotes may hold whitespace, {@code #} and the escapes {@code \"}, {@code \\}, {@code \n}, {@code \r},
     * {@code \t}.
     *
     * @param line the line
     * @param tokens the tokens
     * @throws IOException the io exception
     */
    private static void netrcTokens(String line, List<String> tokens) throws IOException {
        int i = 0;
        while (i < line.length()) {
            char c = line.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '#') {
                return;
            } else if (c == '"') {
                StringBuilder token = new StringBuilder();
                for (i++; ; i++) {
                    if (i >= line.length()) {
                        throw new IOException("unterminated quoted value");
                    }
                    c = line.charAt(i);
                    if (c == '"') {
                        i++;
                        break;
                    }
                    if (c == '\\' && i + 1 < line.length()) {
                        c = line.charAt(++i);
                        c = c == 'n' ? '\n' : c == 'r' ? '\r' : c == 't' ? '\t' : c;
                    }
                    token.append(c);
                }
                tokens.add(token.toString());
            } else {
                int start = i;
                while (i < line.length() && !Character.isWhitespace(line.charAt(i))) {
                    i++;
                }
                tokens.add(line.substring(start, i));
            }
        }
    }

    /**
     * Credentials.
     *
     * @param rawUserInfo the raw user info
     * @return the password authentication
     */
    private static PasswordAuthentication credentials(String rawUserInfo) {
        int colon = rawUserInfo.indexOf(':');
        String user = colon < 0 ? rawUserInfo : rawUserInfo.substring(0, colon);
        String password = colon < 0 ? "" : rawUserInfo.substring(colon + 1);
        return new PasswordAuthentication(decode(user), decode(password).toCharArray());
    }

    /**
     * Decode.
     *
     * @param s the s
     * @return the string
     */
    private static String decode(String s) {
        try {
            return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Same host.
     *
     * @param a the a
     * @param b the b
     * @return true, if successful
     */
    private static boolean sameHost(String a, String b) {
        return a != null && a.equalsIgnoreCase(b);
    }

    /**
     * Env.
     *
     * @param name the name
     * @param alternative the alternative
     * @return the string
     */
    private static String env(String name, String alternative) {
        String value = System.getenv(name);
        if ((value == null || value.trim().isEmpty()) && alternative != null) {
            value = System.getenv(alternative);
        }
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    /** The URI without {@code user:pass@}, safe to print.
     *
     * @param uri the uri
     * @return the string
     */
    static String redact(URI uri) {
        return uri.getRawUserInfo() == null ? uri.toString() : uri.toString().replace(uri.getRawUserInfo() + "@", "");
    }

    /**
     * User agent.
     *
     * @param prefix the prefix
     * @return the string
     */
    private static String userAgent(String prefix) {
        return String.format(
                Locale.ROOT,
                "%s (%s;%s;%s) (%s;%s;%s)",
                prefix,
                System.getProperty("os.name"),
                System.getProperty("os.version"),
                System.getProperty("os.arch"),
                System.getProperty("java.vendor"),
                System.getProperty("java.version"),
                System.getProperty("java.vm.version"));
    }

    /**
     * Delete recursively.
     *
     * @param dir the dir
     * @throws IOException the io exception
     */
    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        Files.walkFileTree(dir, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /**
     * Log.
     *
     * @param msg the msg
     */
    private static void log(String msg) {
        if (VERBOSE) {
            System.out.println(msg);
        }
    }
}
