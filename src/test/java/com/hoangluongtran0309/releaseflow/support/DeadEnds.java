package com.hoangluongtran0309.releaseflow.support;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Places a call cannot get to, and servers that take a request and never answer it: what
 * a delivery meets when its destination is down. A call to the first kind provably never
 * left; a call to the second may have arrived.
 */
public final class DeadEnds implements AutoCloseable {

    /** A host no resolver answers for: {@code .invalid} is reserved for exactly this. */
    public static final String UNRESOLVABLE_HOST = "releaseflow-test.invalid";

    private interface Handler {
        void handle(Socket socket, int connection) throws Exception;
    }

    private final ServerSocket server;
    private final List<Socket> held = new ArrayList<>();
    private final AtomicInteger connections = new AtomicInteger();

    private DeadEnds(ServerSocket server) {
        this.server = server;
    }

    /** A loopback port nothing listens on, so connecting to it is refused. */
    public static int closedPort() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /**
     * A listener whose queue is full and that never accepts, so a connection to it times
     * out opening: the kernel drops the handshake rather than refusing it.
     */
    public static DeadEnds connectTimeout() {
        DeadEnds deadEnd = new DeadEnds(bind(1));
        for (int attempt = 0; attempt < 8; attempt++) {
            Socket filler = new Socket();
            try {
                filler.connect(deadEnd.server.getLocalSocketAddress(), 300);
                deadEnd.held.add(filler);
            } catch (SocketTimeoutException full) {
                close(filler);
                return deadEnd;
            } catch (IOException exception) {
                close(filler);
                throw new IllegalStateException(exception);
            }
        }
        deadEnd.close();
        throw new IllegalStateException("The listener's queue never filled.");
    }

    /** Closes every connection at once: over HTTPS, the TLS handshake fails. */
    public static DeadEnds closesOnAccept() {
        return serve((socket, connection) -> socket.close());
    }

    /** Answers every connection in plain HTTP at once, whatever it was sent, and closes it. */
    public static DeadEnds answersInPlaintext() {
        return serve((socket, connection) -> {
            socket.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            socket.close();
        });
    }

    /** Accepts and never says or reads anything. */
    public static DeadEnds silent() {
        return serve((socket, connection) -> Thread.sleep(60_000));
    }

    /** Reads one HTTP request whole and closes the connection without answering. */
    public static DeadEnds dropsAfterRequest() {
        return serve((socket, connection) -> {
            readRequest(socket.getInputStream());
            socket.close();
        });
    }

    /** Reads one HTTP request whole and resets the connection. */
    public static DeadEnds resetsAfterRequest() {
        return serve((socket, connection) -> {
            readRequest(socket.getInputStream());
            socket.setSoLinger(true, 0);
            socket.close();
        });
    }

    /** Reads one HTTP request whole and never answers it. */
    public static DeadEnds stallsAfterRequest() {
        return serve((socket, connection) -> {
            readRequest(socket.getInputStream());
            Thread.sleep(60_000);
        });
    }

    /**
     * Answers the first request with {@code json} and stops listening before it does, so
     * every later connection is refused: a token call that worked, then a call that could
     * not connect.
     */
    public static DeadEnds answersThenRefuses(String json) {
        DeadEnds[] self = new DeadEnds[1];
        self[0] = serve((socket, connection) -> {
            readRequest(socket.getInputStream());
            self[0].server.close();
            answer(socket.getOutputStream(), json, true);
            socket.close();
        });
        return self[0];
    }

    /** Answers the first request with {@code json}, then reads the next and closes without answering. */
    public static DeadEnds answersThenDrops(String json) {
        AtomicInteger answered = new AtomicInteger();
        return serve((socket, connection) -> {
            InputStream in = socket.getInputStream();
            while (readRequest(in)) {
                if (answered.getAndIncrement() > 0) {
                    socket.close();
                    return;
                }
                answer(socket.getOutputStream(), json, false);
            }
        });
    }

    /**
     * An SMTP server that takes the conversation as far as {@code DATA} and then, if
     * {@code readsMessage}, reads the message and never answers it; otherwise it stops
     * reading, so a large message cannot be written.
     */
    public static DeadEnds smtpStallsAtData(boolean readsMessage) {
        return serve((socket, connection) -> {
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            OutputStream out = socket.getOutputStream();
            say(out, "220 dead-end ESMTP");
            String line;
            while ((line = in.readLine()) != null) {
                String command = line.toUpperCase(Locale.ROOT);
                if (command.startsWith("EHLO") || command.startsWith("HELO")) {
                    say(out, "250 dead-end");
                } else if (command.startsWith("MAIL") || command.startsWith("RCPT")) {
                    say(out, "250 OK");
                } else if (command.startsWith("DATA")) {
                    say(out, "354 Go ahead");
                    if (readsMessage) {
                        while ((line = in.readLine()) != null && !line.equals(".")) {
                            // The message is read and never answered.
                        }
                    }
                    Thread.sleep(60_000);
                    return;
                } else {
                    say(out, "250 OK");
                }
            }
        });
    }

    public int port() {
        return server.getLocalPort();
    }

    /** {@code scheme://127.0.0.1:port}. */
    public String origin(String scheme) {
        return scheme + "://127.0.0.1:" + port();
    }

    @Override
    public void close() {
        held.forEach(DeadEnds::close);
        try {
            server.close();
        } catch (IOException ignored) {
            // Closing is best effort.
        }
    }

    private static DeadEnds serve(Handler handler) {
        DeadEnds deadEnd = new DeadEnds(bind(50));
        Thread acceptor = new Thread(() -> {
            while (!deadEnd.server.isClosed()) {
                try {
                    Socket socket = deadEnd.server.accept();
                    int connection = deadEnd.connections.getAndIncrement();
                    synchronized (deadEnd.held) {
                        deadEnd.held.add(socket);
                    }
                    Thread worker = new Thread(() -> {
                        try {
                            handler.handle(socket, connection);
                        } catch (Exception ignored) {
                            // A dead end fails however its caller leaves.
                        }
                    }, "dead-end-" + deadEnd.port());
                    worker.setDaemon(true);
                    worker.start();
                } catch (IOException closed) {
                    return;
                }
            }
        }, "dead-end-acceptor");
        acceptor.setDaemon(true);
        acceptor.start();
        return deadEnd;
    }

    private static ServerSocket bind(int backlog) {
        try {
            ServerSocket server = new ServerSocket();
            server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), backlog);
            return server;
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** Reads one request's head and body; false when the connection ended first. */
    private static boolean readRequest(InputStream in) throws IOException {
        StringBuilder head = new StringBuilder();
        int next;
        while ((next = in.read()) != -1) {
            head.append((char) next);
            if (head.length() >= 4 && head.substring(head.length() - 4).equals("\r\n\r\n")) {
                break;
            }
        }
        if (next == -1) {
            return false;
        }
        int length = 0;
        for (String line : head.toString().split("\r\n")) {
            if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                length = Integer.parseInt(line.substring("content-length:".length()).strip());
            }
        }
        in.readNBytes(length);
        return true;
    }

    private static void answer(OutputStream out, String json, boolean close) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + body.length
                + (close ? "\r\nConnection: close" : "") + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static void say(OutputStream out, String line) throws IOException {
        out.write((line + "\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static void close(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Closing is best effort.
        }
    }
}
