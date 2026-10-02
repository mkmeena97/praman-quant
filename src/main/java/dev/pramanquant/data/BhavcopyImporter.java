package dev.pramanquant.data;

import java.nio.file.Path;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads one NSE daily file into the raw price table, all or nothing. Loading the same file again
 * does nothing; a different file for a date that is already loaded is refused.
 */
@Service
public class BhavcopyImporter {

    public enum Status { IMPORTED, ALREADY_LOADED }

    public record ImportResult(Status status, String fileName, java.time.LocalDate tradeDate,
            int rows, int flags) {}

    private final PriceStore store;
    private final BhavcopyParser parser = new BhavcopyParser();
    private final DataQualityChecker checker = new DataQualityChecker();

    BhavcopyImporter(PriceStore store) {
        this.store = store;
    }

    @Transactional
    public ImportResult importFile(Path path) {
        ParsedFile file = parser.parse(path);

        var existing = store.findByTradeDate(file.tradeDate());
        if (existing.isPresent()) {
            if (existing.get().sha256().equals(file.sha256())) {
                return new ImportResult(Status.ALREADY_LOADED, file.fileName(), file.tradeDate(),
                        existing.get().rowCount(), existing.get().flagCount());
            }
            throw new IllegalStateException(file.fileName() + ": " + file.tradeDate()
                    + " is already loaded from a different file. Raw data is never replaced; "
                    + "check which file is correct before changing anything.");
        }

        List<DqFlag> flags = checker.check(file.rows());
        long fileId = store.insertFile(file, flags.size());
        store.insertPrices(fileId, file.rows());
        store.insertFlags(flags);
        return new ImportResult(Status.IMPORTED, file.fileName(), file.tradeDate(), file.rows().size(), flags.size());
    }
}
