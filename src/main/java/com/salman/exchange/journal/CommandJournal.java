package com.salman.exchange.journal;

/** Write-ahead log of accepted commands, the basis for crash recovery by deterministic replay. */
public interface CommandJournal extends AutoCloseable {

    CommandJournal NONE = new CommandJournal() {
        @Override
        public void append(Command command) {
        }

        @Override
        public void close() {
        }
    };

    void append(Command command);

    @Override
    void close();
}
