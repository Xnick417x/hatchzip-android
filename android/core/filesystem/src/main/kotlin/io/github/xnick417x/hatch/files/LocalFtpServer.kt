package io.github.xnick417x.hatch.files

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.Serializable

// Configuration for the built-in local Wi-Fi FTP server.
@Serializable
data class LocalFtpConfig(
    val port: Int = 2121,
    val anonymous: Boolean = true,
    val username: String = "hatchzip",
    val password: String = "",
    val rootPath: String = "",
    val readOnly: Boolean = false,
)

// Live status emitted by the local Wi-Fi FTP server.
data class LocalFtpStatus(
    val running: Boolean = false,
    val url: String? = null,
    val port: Int = 2121,
    val clients: Int = 0,
    val readOnly: Boolean = false,
    val anonymous: Boolean = true,
    val username: String = "hatchzip",
    val error: String? = null,
)

// Pure-Kotlin RFC-959 FTP server exposing device storage over the local Wi-Fi network.
class LocalFtpServer(
    private val config: LocalFtpConfig,
    private val onStatus: (LocalFtpStatus) -> Unit,
) {
    private val rootDir: File = File(
        config.rootPath.takeIf { it.isNotBlank() && File(it).isDirectory } ?: StorageAccess.internalRoot,
    ).canonicalFile
    private val activeClients = AtomicInteger(0)
    private val executor = Executors.newCachedThreadPool()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var running = false
    private var boundIp: String = "127.0.0.1"
    private var boundPort: Int = config.port.coerceIn(1024, 65535)

    fun start(): Result<LocalFtpStatus> = runCatching {
        val port = config.port.coerceIn(1024, 65535)
        val socket = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(port))
        }
        serverSocket = socket
        boundPort = socket.localPort
        boundIp = findLanIpAddress() ?: "127.0.0.1"
        running = true
        val status = currentStatus()
        onStatus(status)
        executor.execute { acceptLoop(socket) }
        status
    }.onFailure { err ->
        onStatus(
            LocalFtpStatus(
                running = false,
                port = config.port,
                readOnly = config.readOnly,
                anonymous = config.anonymous,
                username = config.username,
                error = err.message ?: "Could not start FTP server.",
            ),
        )
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        executor.shutdownNow()
        onStatus(
            LocalFtpStatus(
                running = false,
                url = null,
                port = boundPort,
                clients = 0,
                readOnly = config.readOnly,
                anonymous = config.anonymous,
                username = config.username,
            ),
        )
    }

    private fun currentStatus(): LocalFtpStatus = LocalFtpStatus(
        running = running,
        url = if (running) "ftp://$boundIp:$boundPort" else null,
        port = boundPort,
        clients = activeClients.get(),
        readOnly = config.readOnly,
        anonymous = config.anonymous,
        username = config.username,
    )

    private fun acceptLoop(socket: ServerSocket) {
        while (running && !socket.isClosed) {
            val client = runCatching { socket.accept() }.getOrNull() ?: break
            executor.execute { handleClient(client) }
        }
    }

    private fun handleClient(socket: Socket) {
        activeClients.incrementAndGet()
        onStatus(currentStatus())
        var pasvServer: ServerSocket? = null
        var activeDataTarget: InetSocketAddress? = null
        fun openDataSocket(): Socket? {
            val listener = pasvServer
            if (listener != null) {
                pasvServer = null
                return try {
                    listener.accept()
                } finally {
                    runCatching { listener.close() }
                }
            }
            val target = activeDataTarget ?: return null
            activeDataTarget = null
            return Socket().apply { connect(target, 15_000) }
        }
        try {
            socket.soTimeout = 180_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
            fun send(line: String) {
                writer.write(line)
                writer.write("\r\n")
                writer.flush()
            }

            var cwd = "/"
            var user: String? = null
            var authed = false
            var renameFrom: File? = null
            var restartAt = 0L

            send("220 HatchZip FTP server ready")
            while (running && !socket.isClosed) {
                val rawLine = reader.readLine() ?: break
                val line = rawLine.trimEnd('\r', '\n')
                if (line.isEmpty()) continue
                val space = line.indexOf(' ')
                val cmd = (if (space < 0) line else line.substring(0, space)).uppercase(Locale.ROOT)
                val arg = if (space < 0) "" else line.substring(space + 1)

                when (cmd) {
                    "USER" -> {
                        user = arg.trim()
                        if (config.anonymous) {
                            authed = true
                            send("230 Anonymous login ok")
                        } else {
                            send("331 Password required")
                        }
                    }
                    "PASS" -> {
                        if (config.anonymous) {
                            authed = true
                            send("230 Login successful")
                        } else if (user == config.username && arg == config.password) {
                            authed = true
                            send("230 Login successful")
                        } else {
                            authed = false
                            send("530 Login incorrect")
                        }
                    }
                    "SYST" -> send("215 UNIX Type: L8")
                    "FEAT" -> {
                        send("211-Features:")
                        send(" UTF8")
                        send(" SIZE")
                        send(" MDTM")
                        send(" REST STREAM")
                        send(" MLST type*;size*;modify*;perm*;")
                        send(" MLSD")
                        send(" PASV")
                        send(" EPSV")
                        send("211 End")
                    }
                    "OPTS" -> {
                        if (arg.uppercase(Locale.ROOT).startsWith("UTF8")) send("200 UTF8 enabled")
                        else send("501 Option not supported")
                    }
                    "NOOP" -> send("200 OK")
                    "QUIT" -> {
                        send("221 Goodbye")
                        break
                    }
                    else -> {
                        if (!authed) {
                            send("530 Please login with USER and PASS")
                            continue
                        }
                        when (cmd) {
                            "TYPE" -> send("200 Type set to ${arg.ifBlank { "I" }}")
                            "PWD", "XPWD" -> send("257 \"${cwd.replace("\"", "\"\"")}\" is current directory")
                            "CWD" -> {
                                val next = resolveVirtualPath(cwd, arg)
                                val dir = resolveJailedFile(rootDir, next)
                                if (dir != null && dir.isDirectory) {
                                    cwd = next
                                    send("250 Directory changed to $cwd")
                                } else {
                                    send("550 Directory not found")
                                }
                            }
                            "CDUP" -> {
                                cwd = RemotePaths.parent(cwd) ?: "/"
                                send("250 Directory changed to $cwd")
                            }
                            "PASV" -> {
                                runCatching { pasvServer?.close() }
                                activeDataTarget = null
                                val listener = ServerSocket(0).apply { soTimeout = 30_000 }
                                pasvServer = listener
                                val p = listener.localPort
                                val ip = (socket.localAddress as? Inet4Address)?.hostAddress ?: boundIp
                                val octets = ip.split('.')
                                if (octets.size == 4) {
                                    send("227 Entering Passive Mode (${octets[0]},${octets[1]},${octets[2]},${octets[3]},${p / 256},${p % 256})")
                                } else {
                                    send("425 Could not enter passive mode")
                                }
                            }
                            "EPSV" -> {
                                runCatching { pasvServer?.close() }
                                activeDataTarget = null
                                val listener = ServerSocket(0).apply { soTimeout = 30_000 }
                                pasvServer = listener
                                send("229 Entering Extended Passive Mode (|||${listener.localPort}|)")
                            }
                            "PORT" -> {
                                runCatching { pasvServer?.close() }
                                pasvServer = null
                                val parsed = parsePortArg(arg)
                                if (parsed != null) {
                                    activeDataTarget = parsed
                                    send("200 PORT command successful")
                                } else {
                                    send("501 Invalid PORT argument")
                                }
                            }
                            "SIZE" -> {
                                val file = resolveJailedFile(rootDir, resolveVirtualPath(cwd, arg))
                                if (file != null && file.isFile) send("213 ${file.length()}")
                                else send("550 File not found")
                            }
                            "MDTM" -> {
                                val file = resolveJailedFile(rootDir, resolveVirtualPath(cwd, arg))
                                if (file != null && file.exists()) send("213 ${formatUtcTimestamp(file.lastModified())}")
                                else send("550 File not found")
                            }
                            "REST" -> {
                                val offset = arg.trim().toLongOrNull()
                                if (offset != null && offset >= 0L) {
                                    restartAt = offset
                                    send("350 Restarting at $offset")
                                } else {
                                    send("501 Invalid offset")
                                }
                            }
                            "LIST", "NLST", "MLSD" -> {
                                val targetArg = arg.trim().let { raw ->
                                    if (cmd == "LIST" && raw.startsWith("-")) raw.substringAfter(' ', "") else raw
                                }
                                val dir = resolveJailedFile(rootDir, resolveVirtualPath(cwd, targetArg))
                                if (dir == null || !dir.isDirectory) {
                                    send("550 Directory not found")
                                } else if (pasvServer == null && activeDataTarget == null) {
                                    send("425 Use PASV or PORT first")
                                } else {
                                    send("150 Opening data connection")
                                    val ok = runCatching {
                                        val dataSocket = openDataSocket() ?: error("No data socket")
                                        dataSocket.use { data ->
                                            val out = BufferedWriter(OutputStreamWriter(data.getOutputStream(), Charsets.UTF_8))
                                            val entries = dir.listFiles().orEmpty().sortedBy { it.name.lowercase(Locale.ROOT) }
                                            for (f in entries) {
                                                val row = when (cmd) {
                                                    "NLST" -> f.name
                                                    "MLSD" -> formatMlsdEntry(f, config.readOnly)
                                                    else -> formatListEntry(f)
                                                }
                                                out.write(row)
                                                out.write("\r\n")
                                            }
                                            out.flush()
                                        }
                                    }.isSuccess
                                    if (ok) send("226 Transfer complete") else send("426 Transfer failed")
                                }
                            }
                            "MLST" -> {
                                val target = resolveJailedFile(rootDir, resolveVirtualPath(cwd, arg))
                                if (target != null && target.exists()) {
                                    send("250-Listing ${target.name}")
                                    send(" ${formatMlsdEntry(target, config.readOnly)}")
                                    send("250 End")
                                } else {
                                    send("550 Not found")
                                }
                            }
                            "RETR" -> {
                                val file = resolveJailedFile(rootDir, resolveVirtualPath(cwd, arg))
                                val offset = restartAt
                                restartAt = 0L
                                if (file == null || !file.isFile) {
                                    send("550 File not found")
                                } else if (pasvServer == null && activeDataTarget == null) {
                                    send("425 Use PASV or PORT first")
                                } else {
                                    send("150 Opening binary data connection")
                                    val ok = runCatching {
                                        val dataSocket = openDataSocket() ?: error("No data socket")
                                        dataSocket.use { data ->
                                            BufferedOutputStream(data.getOutputStream()).use { out ->
                                                if (offset > 0L) {
                                                    RandomAccessFile(file, "r").use { raf ->
                                                        raf.seek(offset.coerceAtMost(file.length()))
                                                        val buf = ByteArray(64 * 1024)
                                                        while (true) {
                                                            val read = raf.read(buf)
                                                            if (read <= 0) break
                                                            out.write(buf, 0, read)
                                                        }
                                                    }
                                                } else {
                                                    BufferedInputStream(FileInputStream(file)).use { input ->
                                                        input.copyTo(out, 64 * 1024)
                                                    }
                                                }
                                                out.flush()
                                            }
                                        }
                                    }.isSuccess
                                    if (ok) send("226 Transfer complete") else send("426 Transfer failed")
                                }
                            }
                            "STOR" -> {
                                restartAt = 0L
                                if (config.readOnly) {
                                    send("550 Server is read only")
                                } else if (pasvServer == null && activeDataTarget == null) {
                                    send("425 Use PASV or PORT first")
                                } else {
                                    val target = resolveJailedFile(rootDir, resolveVirtualPath(cwd, arg))
                                    if (target == null) {
                                        send("550 Invalid path")
                                    } else {
                                        send("150 Ready to receive data")
                                        val ok = runCatching {
                                            target.parentFile?.mkdirs()
                                            val dataSocket = openDataSocket() ?: error("No data socket")
                                            dataSocket.use { data ->
                                                BufferedOutputStream(FileOutputStream(target)).use { out ->
                                                    BufferedInputStream(data.getInputStream()).copyTo(out, 64 * 1024)
                                                    out.flush()
                                                }
                                            }
                                        }.isSuccess
                                        if (ok) send("226 Transfer complete") else send("426 Transfer failed")
                                    }
                                }
                            }
                            "MKD", "XMKD" -> {
                                if (config.readOnly) {
                                    send("550 Server is read only")
                                } else {
                                    val next = resolveVirtualPath(cwd, arg)
                                    val target = resolveJailedFile(rootDir, next)
                                    if (target != null && target.mkdirs()) send("257 \"$next\" created")
                                    else send("550 Could not create directory")
                                }
                            }
                            "RMD", "XRMD" -> {
                                if (config.readOnly) {
                                    send("550 Server is read only")
                                } else {
                                    val target = resolveJailedFile(rootDir, resolveVirtualPath(cwd, arg))
                                    if (target != null && target != rootDir && target.isDirectory && target.deleteRecursively()) {
                                        send("250 Directory removed")
                                    } else {
                                        send("550 Could not remove directory")
                                    }
                                }
                            }
                            "DELE" -> {
                                if (config.readOnly) {
                                    send("550 Server is read only")
                                } else {
                                    val target = resolveJailedFile(rootDir, resolveVirtualPath(cwd, arg))
                                    if (target != null && target.isFile && target.delete()) send("250 File deleted")
                                    else send("550 Could not delete file")
                                }
                            }
                            "RNFR" -> {
                                if (config.readOnly) {
                                    send("550 Server is read only")
                                } else {
                                    val target = resolveJailedFile(rootDir, resolveVirtualPath(cwd, arg))
                                    if (target != null && target.exists() && target != rootDir) {
                                        renameFrom = target
                                        send("350 Ready for RNTO")
                                    } else {
                                        renameFrom = null
                                        send("550 File not found")
                                    }
                                }
                            }
                            "RNTO" -> {
                                val src = renameFrom
                                renameFrom = null
                                if (config.readOnly) {
                                    send("550 Server is read only")
                                } else if (src == null) {
                                    send("503 Send RNFR first")
                                } else {
                                    val dst = resolveJailedFile(rootDir, resolveVirtualPath(cwd, arg))
                                    if (dst != null && src.renameTo(dst)) send("250 Renamed")
                                    else send("550 Rename failed")
                                }
                            }
                            else -> send("502 Command not implemented")
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Client disconnected or timed out.
        } finally {
            runCatching { pasvServer?.close() }
            runCatching { socket.close() }
            activeClients.decrementAndGet()
            if (running) onStatus(currentStatus())
        }
    }

    companion object {
        // Parses an RFC-959 PORT h1,h2,h3,h4,p1,p2 argument into an active-mode socket address.
        fun parsePortArg(arg: String): InetSocketAddress? {
            val parts = arg.trim().split(',').mapNotNull { it.trim().toIntOrNull() }
            if (parts.size != 6) return null
            if (parts.any { it !in 0..255 }) return null
            val port = (parts[4] shl 8) or parts[5]
            if (port !in 1..65535) return null
            return InetSocketAddress("${parts[0]}.${parts[1]}.${parts[2]}.${parts[3]}", port)
        }

        // Resolves an FTP client argument against cwd into a normalized virtual POSIX path.
        fun resolveVirtualPath(cwd: String, arg: String): String {
            val trimmed = arg.trim()
            if (trimmed.isEmpty()) return RemotePaths.normalize(cwd)
            return if (trimmed.startsWith("/")) RemotePaths.normalize(trimmed)
            else RemotePaths.normalize(RemotePaths.join(cwd, trimmed))
        }

        // Resolves a virtual path under rootDir and rejects any escape outside rootDir.
        fun resolveJailedFile(rootDir: File, virtualPath: String): File? {
            val canonicalRoot = rootDir.canonicalFile
            val rel = RemotePaths.normalize(virtualPath).removePrefix("/")
            val candidate = if (rel.isEmpty()) canonicalRoot else File(canonicalRoot, rel).canonicalFile
            val rootPath = canonicalRoot.path.trimEnd(File.separatorChar)
            val candPath = candidate.path
            return if (candPath == rootPath || candPath.startsWith("$rootPath${File.separatorChar}")) candidate else null
        }

        fun formatUtcTimestamp(millis: Long): String {
            val fmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            return fmt.format(Date(millis.coerceAtLeast(0L)))
        }

        fun formatMlsdEntry(file: File, readOnly: Boolean): String {
            val type = if (file.isDirectory) "dir" else "file"
            val perm = if (file.isDirectory) {
                if (readOnly) "el" else "cdeflmp"
            } else {
                if (readOnly) "r" else "adfrw"
            }
            val sizePart = if (file.isDirectory) "" else "size=${file.length()};"
            return "type=$type;${sizePart}modify=${formatUtcTimestamp(file.lastModified())};perm=$perm; ${file.name}"
        }

        fun formatListEntry(file: File): String {
            val perms = if (file.isDirectory) "drwxr-xr-x" else "-rw-r--r--"
            val size = if (file.isDirectory) 0L else file.length()
            val fmt = SimpleDateFormat("MMM dd HH:mm", Locale.US)
            val date = fmt.format(Date(file.lastModified().coerceAtLeast(0L)))
            return "$perms 1 owner group $size $date ${file.name}"
        }

        // Picks the best LAN IPv4 address, preferring Wi-Fi interfaces over cellular or loopback.
        fun findLanIpAddress(): String? = runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            var fallback: String? = null
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback || ni.isVirtual) continue
                val addrs = ni.inetAddresses.toList().filterIsInstance<Inet4Address>()
                for (addr in addrs) {
                    if (addr.isLoopbackAddress) continue
                    val ip = addr.hostAddress ?: continue
                    if (ni.name.startsWith("wlan", ignoreCase = true) || ni.name.startsWith("ap", ignoreCase = true)) {
                        return@runCatching ip
                    }
                    if (addr.isSiteLocalAddress && fallback == null) fallback = ip
                }
            }
            fallback
        }.getOrNull()
    }
}
