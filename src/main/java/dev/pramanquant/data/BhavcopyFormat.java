package dev.pramanquant.data;

import java.util.List;

/** The two layouts NSE has used for the daily equity file. The header must match exactly. */
public enum BhavcopyFormat {

    /** Until 8 July 2024: cmDDMONYYYYbhav.csv.zip. Note the empty last column (trailing comma). */
    OLD_CM(
            List.of("SYMBOL", "SERIES", "OPEN", "HIGH", "LOW", "CLOSE", "LAST", "PREVCLOSE",
                    "TOTTRDQTY", "TOTTRDVAL", "TIMESTAMP", "TOTALTRADES", "ISIN", ""),
            new Layout(10, 0, 1, 12, 2, 3, 4, 5, 6, 7, 8, 9, 11)),

    /** From 9 July 2024 (UDiFF): BhavCopy_NSE_CM_0_0_0_YYYYMMDD_F_0000.csv.zip. */
    UDIFF_CM(
            List.of("TradDt", "BizDt", "Sgmt", "Src", "FinInstrmTp", "FinInstrmId", "ISIN", "TckrSymb",
                    "SctySrs", "XpryDt", "FininstrmActlXpryDt", "StrkPric", "OptnTp", "FinInstrmNm",
                    "OpnPric", "HghPric", "LwPric", "ClsPric", "LastPric", "PrvsClsgPric", "UndrlygPric",
                    "SttlmPric", "OpnIntrst", "ChngInOpnIntrst", "TtlTradgVol", "TtlTrfVal",
                    "TtlNbOfTxsExctd", "SsnId", "NewBrdLotQty", "Rmks", "Rsvd1", "Rsvd2", "Rsvd3", "Rsvd4"),
            new Layout(0, 7, 8, 6, 14, 15, 16, 17, 18, 19, 24, 25, 26));

    /** Zero-based column positions of the fields we keep. */
    record Layout(int date, int symbol, int series, int isin, int open, int high, int low, int close,
            int last, int prevClose, int qty, int value, int trades) {}

    final List<String> header;
    final Layout layout;

    BhavcopyFormat(List<String> header, Layout layout) {
        this.header = header;
        this.layout = layout;
    }

    static BhavcopyFormat detect(List<String> actualHeader) {
        for (BhavcopyFormat f : values()) {
            if (f.header.equals(actualHeader)) {
                return f;
            }
            // A few old days (seen: 10 Jul 2017) have no trailing comma, so no empty last column.
            int n = f.header.size();
            if (f == OLD_CM && f.header.get(n - 1).isEmpty() && f.header.subList(0, n - 1).equals(actualHeader)) {
                return f;
            }
        }
        return null;
    }
}
