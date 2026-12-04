package com.salman.exchange.journal;

import com.salman.exchange.engine.OrderRequest;
import com.salman.exchange.engine.OrderType;
import com.salman.exchange.engine.Side;
import com.salman.exchange.engine.TimeInForce;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Appends one line per command to a text file:
 * <pre>
 * N|timestamp|trader|symbol|side|type|tif|priceTicks|quantity
 * C|timestamp|symbol|orderId|trader
 * </pre>
 * Each line is flushed as it is written. A production system would batch writes and fsync per batch
 * (group commit) to trade a little latency for much higher throughput.
 */
public final class FileCommandJournal implements CommandJournal {

    private final BufferedWriter writer;

    public FileCommandJournal(Path file) {
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            this.writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot open journal " + file, e);
        }
    }

    @Override
    public synchronized void append(Command command) {
        try {
            writer.write(encode(command));
            writer.newLine();
            writer.flush();
        } catch (IOException e) {
            throw new UncheckedIOException("Journal write failed", e);
        }
    }

    @Override
    public synchronized void close() {
        try {
            writer.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Reads every command in a journal file, in order. A missing file means an empty journal. */
    public static List<Command> readAll(Path file) {
        if (!Files.exists(file)) {
            return List.of();
        }
        try {
            List<Command> commands = new ArrayList<>();
            int lineNo = 0;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                lineNo++;
                if (line.isBlank()) {
                    continue;
                }
                try {
                    commands.add(decode(line));
                } catch (RuntimeException e) {
                    throw new IllegalStateException("Corrupt journal line " + lineNo + ": " + line, e);
                }
            }
            return commands;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read journal " + file, e);
        }
    }

    static String encode(Command command) {
        if (command instanceof Command.NewOrder n) {
            OrderRequest r = n.request();
            return String.join("|", "N", Long.toString(n.timestamp()), r.traderId(), r.symbol(), r.side().name(),
                    r.type().name(), r.timeInForce().name(), Long.toString(r.priceTicks()), Long.toString(r.quantity()));
        }
        Command.Cancel c = (Command.Cancel) command;
        return String.join("|", "C", Long.toString(c.timestamp()), c.symbol(), Long.toString(c.orderId()), c.traderId());
    }

    static Command decode(String line) {
        String[] f = line.split("\\|", -1);
        return switch (f[0]) {
            case "N" -> new Command.NewOrder(new OrderRequest(f[2], f[3], Side.valueOf(f[4]), OrderType.valueOf(f[5]),
                    TimeInForce.valueOf(f[6]), Long.parseLong(f[7]), Long.parseLong(f[8])), Long.parseLong(f[1]));
            case "C" -> new Command.Cancel(f[2], Long.parseLong(f[3]), f[4], Long.parseLong(f[1]));
            default -> throw new IllegalArgumentException("Unknown record type " + f[0]);
        };
    }
}
