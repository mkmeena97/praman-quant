package dev.pramanquant.data;

/** A file that cannot be trusted. The importer refuses the whole file; nothing is guessed or repaired. */
public class BhavcopyParseException extends RuntimeException {

    public BhavcopyParseException(String message) {
        super(message);
    }
}
