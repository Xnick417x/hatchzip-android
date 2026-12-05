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
import java.net.InetAddress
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
    val username: String = "Hatch",
    val password: String = "",
    val rootPath: String = "",
    val readOnly: Boolean = false,
    // The saved password could not be decrypted; the server won't start until a new one is set.
    val passwordUnreadable: Boolean = false,
    // The address to serve on when the phone is on two Wi-Fi networks at once; empty picks one itself.
    val preferredAddress: String = "",
)

// Live status emitted by the local Wi-Fi FTP server.
data class LocalFtpStatus(
    val running: Boolean = false,
    val url: String? = null,
    val port: Int = 2121,
    val clients: Int = 0,
    val readOnly: Boolean = false,
    val anonymous: Boolean = true,
    val username: String = "Hatch",
    val error: String? = null,
    // Running but Wi-Fi and hotspot are both gone; nothing is listening until one comes back.
    val waitingForNetwork: Boolean = false,
)

// Pure-Kotlin RFC-959 FTP server exposing device storage over the local Wi-Fi network.
class LocalFtpServer(
    private val config: LocalFtpConfig,
    // Servable addresses, best first; tests pass loopback here.
    private val lanAddresses: () -> List<String> = { findLanIpAddresses() },
    private val onStatus: (LocalFtpStatus) -> Unit,
) {
    private val rootDir: File = File(
        config.rootPath.takeIf { it.isNotBlank() && File(it).isDirectory } ?: StorageAccess.internalRoot,
    ).canonicalFile
    private val activeClients = AtomicInteger(0)
    // Open control connections, closed all at once by stop.
    private val clients = java.util.concurrent.ConcurrentHashMap.newKeySet<Socket>()
    // Wrong passwords per device across all its connections, and until when a device is locked out.
    private val failuresByDevice = java.util.concurrent.ConcurrentHashMap<InetAddress, Int>()
    private val lockedUntil = java.util.concurrent.ConcurrentHashMap<InetAddress, Long>()
    @Volatile private var idleSince = System.currentTimeMillis()
    private val executor = Executors.newCachedThreadPool()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var running = false
    @Volatile private var boundIp: String? = null
    // Stop and a rebind after a Wi-Fi change take turns, so a rebind can't open a socket after Stop closed the last one.
    private val socketLock = Any()
    @Volatile private var boundPort: Int = config.port.coerceIn(1024, 65535)

    fun start(): Result<LocalFtpStatus> = runCatching {
        if (!config.anonymous && (config.password.isEmpty() || config.passwordUnreadable)) error(NO_PASSWORD_MESSAGE)
        val ip = orderedAddresses().firstOrNull() ?: error(NO_NETWORK_MESSAGE)
        bindTo(ip)
        running = true
        val status = currentStatus()
        onStatus(status)
        executor.execute { watchNetwork() }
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

    // reason is shown on the server card, e.g. when the server stops itself after going unused.
    fun stop(reason: String? = null) {
        synchronized(socketLock) {
            running = false
            runCatching { serverSocket?.close() }
            serverSocket = null
        }
        clients.forEach { runCatching { it.close() } }
        clients.clear()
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
                error = reason,
            ),
        )
    }

    // Listens on the Wi-Fi or hotspot address only; the wildcard address would also serve mobile data, which can be reachable from the internet.
    private fun bindTo(ip: String) {
        val socket = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getByName(ip), config.port.coerceIn(1024, 65535)))
        }
        serverSocket = socket
        boundPort = socket.localPort
        boundIp = ip
        try {
            executor.execute { acceptLoop(socket) }
        } catch (e: Exception) {
            runCatching { socket.close() }
            serverSocket = null
            throw e
        }
    }

    // The bound address dies with its network, so follow Wi-Fi as it drops and comes back.
    private fun watchNetwork() {
        while (running) {
            try {
                Thread.sleep(NETWORK_CHECK_MS)
            } catch (_: InterruptedException) {
                return
            }
            if (!running) return
            // A forgotten server stops itself once nobody has been connected for a while.
            if (activeClients.get() == 0 && System.currentTimeMillis() - idleSince >= IDLE_TIMEOUT_MS) {
                stop(IDLE_MESSAGE)
                return
            }
            val current = boundIp
            val available = orderedAddresses()
            if (current != null && current in available) continue
            val next = available.firstOrNull()
            if (next == current) continue
            synchronized(socketLock) {
                if (!running) return
                runCatching { serverSocket?.close() }
                serverSocket = null
                boundIp = null
                if (next != null) runCatching { bindTo(next) }
            }
            if (running) onStatus(currentStatus())
        }
    }

    // The chosen address first, when the phone has it.
    private fun orderedAddresses(): List<String> {
        val all = lanAddresses()
        val chosen = config.preferredAddress
        return if (chosen.isNotEmpty() && chosen in all) listOf(chosen) + (all - chosen) else all
    }

    private fun currentStatus(): LocalFtpStatus = LocalFtpStatus(
        running = running,
        url = boundIp?.takeIf { running }?.let { "ftp://$it:$boundPort" },
        waitingForNetwork = running && boundIp == null,
        port = boundPort,
        clients = activeClients.get(),
        readOnly = config.readOnly,
        anonymous = config.anonymous,
        username = config.username,
    )

    private fun acceptLoop(socket: ServerSocket) {
        while (running && !socket.isClosed) {
            val client = runCatching { socket.accept() }.getOrNull() ?: break
            val locked = (lockedUntil[client.inetAddress] ?: 0L) > System.currentTimeMillis()
            if (locked || clients.size >= MAX_CLIENTS) {
                refuse(client, if (locked) "421 Too many failed logins, try again later" else "421 Too many connections")
                continue
            }
            clients.add(client)
            val accepted = runCatching { executor.execute { handleClient(client) } }
            if (accepted.isFailure) {
                clients.remove(client)
                runCatching { client.close() }
            }
        }
    }

    private fun refuse(client: Socket, reply: String) {
        runCatching {
            client.getOutputStream().write("$reply\r\n".toByteArray(Charsets.UTF_8))
            client.close()
        }
    }

    // Reads one command line, refusing lines longer than any real FTP command so a client can't fill memory.
    private fun readCommand(reader: BufferedReader): String? {
        val line = StringBuilder()
        while (true) {
            val c = reader.read()
            if (c < 0) return if (line.isEmpty()) null else line.toString()
            if (c == '\n'.code) return line.toString()
            if (line.length >= MAX_COMMAND_CHARS) throw java.io.IOException("Command too long")
            line.append(c.toChar())
        }
    }

    private fun handleClient(socket: Socket) {
        activeClients.incrementAndGet()
        idleSince = System.currentTimeMillis()
        onStatus(currentStatus())
        var pasvServer: ServerSocket? = null
        var activeDataTarget: InetSocketAddress? = null
        val clientAddress: InetAddress = socket.inetAddress
        fun openDataSocket(): Socket? {
            val listener = pasvServer
            if (listener != null) {
                pasvServer = null
                return try {
                    // Only the logged-in client may take the data connection, so another device can't race it to the port.
                    var accepted: Socket? = null
                    repeat(PASSIVE_ACCEPT_TRIES) {
                        if (accepted != null) return@repeat
                        val candidate = listener.accept()
                        if (candidate.inetAddress == clientAddress) accepted = candidate
                        else runCatching { candidate.close() }
                    }
                    accepted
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
            var failedLogins = 0

            send("220 HatchZip FTP server ready")
            while (running && !socket.isClosed) {
                val rawLine = readCommand(reader) ?: break
                // Stop may have come while this client was waiting for its next command.
                if (!running) break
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
                        } else if (config.password.isNotEmpty() && user == config.username && arg == config.password) {
                            authed = true
                            failuresByDevice.remove(clientAddress)
                            send("230 Login successful")
                        } else {
                            authed = false
                            failedLogins++
                            // Counted per device too, so opening many connections doesn't give more guesses.
                            val total = failuresByDevice.merge(clientAddress, 1) { a, b -> a + b } ?: 1
                            if (total >= MAX_FAILED_LOGINS_PER_DEVICE) {
                                lockedUntil[clientAddress] = System.currentTimeMillis() + LOCKOUT_MS
                                failuresByDevice.remove(clientAddress)
                                send("421 Too many failed logins, try again later")
                                break
                            }
                            // Slows password guessing; a client that keeps failing is dropped.
                            Thread.sleep(FAILED_LOGIN_DELAY_MS)
                            if (failedLogins >= MAX_FAILED_LOGINS) {
                                send("421 Too many failed logins")
                                break
                            }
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
                                val listener = ServerSocket(0, 1, socket.localAddress).apply { soTimeout = 30_000 }
                                pasvServer = listener
                                val p = listener.localPort
                                val ip = (socket.localAddress as? Inet4Address)?.hostAddress ?: boundIp.orEmpty()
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
                                val listener = ServerSocket(0, 1, socket.localAddress).apply { soTimeout = 30_000 }
                                pasvServer = listener
                                send("229 Entering Extended Passive Mode (|||${listener.localPort}|)")
                            }
                            "PORT" -> {
                                runCatching { pasvServer?.close() }
                                pasvServer = null
                                val parsed = parsePortArg(arg)
                                if (parsed != null && parsed.address != clientAddress) {
                                    // Connecting to any other host would let a client use this phone to reach it (FTP bounce).
                                    send("504 PORT must point to your own address")
                                } else if (parsed != null) {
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
                                    // FTP removes empty folders only; computer apps delete the contents first.
                                    if (target != null && target != rootDir && target.isDirectory && target.list()?.isEmpty() == true && target.delete()) {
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
            clients.remove(socket)
            activeClients.decrementAndGet()
            idleSince = System.currentTimeMillis()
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

        const val NO_NETWORK_MESSAGE = "Connect to Wi-Fi or turn on the hotspot to share files."
        const val NO_PASSWORD_MESSAGE = "Set a password for the Wi-Fi server, or turn on anonymous access, then start it again."
        const val IDLE_MESSAGE = "Wi-Fi server stopped after 2 minutes of inactivity."
        private const val IDLE_TIMEOUT_MS = 2 * 60_000L
        private const val NETWORK_CHECK_MS = 3_000L
        private const val PASSIVE_ACCEPT_TRIES = 3
        private const val FAILED_LOGIN_DELAY_MS = 1_500L
        private const val MAX_FAILED_LOGINS = 5
        private const val MAX_FAILED_LOGINS_PER_DEVICE = 10
        private const val LOCKOUT_MS = 5 * 60_000L
        private const val MAX_CLIENTS = 8
        private const val MAX_COMMAND_CHARS = 4096

        // Wi-Fi, hotspot, Ethernet and USB tethering; mobile data (rmnet, ccmni, clat) and VPN (tun) interfaces are never served.
        private val WIFI_PREFIXES = listOf("wlan", "swlan", "ap", "softap")
        private val LAN_INTERFACE_PREFIXES = listOf("wlan", "swlan", "ap", "softap", "wigig", "eth", "rndis", "usb", "ncm")

        fun isLanInterface(name: String): Boolean =
            LAN_INTERFACE_PREFIXES.any { name.startsWith(it, ignoreCase = true) }

        // A private IPv4 address on a LAN interface; carrier NAT (100.64/10) and public addresses are refused.
        fun isServableAddress(interfaceName: String, address: InetAddress): Boolean =
            address is Inet4Address && address.isSiteLocalAddress && isLanInterface(interfaceName)

        // Addresses the server may listen on, Wi-Fi and hotspot first; empty when there is none.
        fun pickLanAddresses(candidates: List<Pair<String, InetAddress>>): List<String> =
            candidates.filter { (name, addr) -> isServableAddress(name, addr) }
                .sortedBy { (name, _) -> if (WIFI_PREFIXES.any { name.startsWith(it, ignoreCase = true) }) 0 else 1 }
                .mapNotNull { it.second.hostAddress }
                .distinct()

        private fun interfaceAddresses(): List<Pair<String, InetAddress>> = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { ni -> ni.inetAddresses.toList().map { ni.name to it } }
        }.getOrDefault(emptyList())

        fun findLanIpAddresses(): List<String> = pickLanAddresses(interfaceAddresses())
    }
}
