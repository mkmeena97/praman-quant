package dev.pramanquant.backtest;

import dev.pramanquant.money.Money;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** One text line per trade and per equity point: the CSV files, and the input to the result hash. */
final class BacktestRecords {

    static final String TRADE_HEADER = "symbol,rule,signal_date,entry_date,entry_qty,entry_price,buy_charges,stop,"
            + "target,exit_date,exit_qty,exit_price,sell_charges,dividends,exit_reason,days_held,net_pnl,entry_ref,exit_ref";
    static final String EQUITY_HEADER = "date,cash,holdings,equity,positions";

    private BacktestRecords() {}

    static String line(Trade t) {
        var p = t.plan();
        return String.join(",", t.symbol(), p.rule(), p.signalDate().toString(), t.entryDate().toString(),
                Long.toString(t.entryQuantity()), plain(t.entryPrice()), plain(t.buyCharges()), plain(p.stop()),
                plain(p.target()), t.exitDate().toString(), Long.toString(t.exitQuantity()), plain(t.exitPrice()),
                plain(t.sellCharges()), plain(t.dividends()), t.exitReason().name(), Integer.toString(t.daysHeld()),
                plain(t.netPnl()), plain(t.entryReference()), plain(t.exitReference()));
    }

    static String line(EquityPoint e) {
        return e.date() + "," + plain(e.cash()) + "," + plain(e.holdings()) + "," + plain(e.equity()) + ","
                + e.positions();
    }

    /** SHA-256 over every trade line and every equity line, in order. Same inputs must give the same hash. */
    static String resultHash(BacktestResult r) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (Trade t : r.trades()) {
                md.update((line(t) + "\n").getBytes(StandardCharsets.UTF_8));
            }
            for (EquityPoint e : r.equity()) {
                md.update((line(e) + "\n").getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String plain(Money m) {
        return m.amount().toPlainString();
    }
}
