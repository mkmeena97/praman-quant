package dev.pramanquant;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class PramanQuantApplication {

    /**
     * Indian markets run on IST, so the whole app uses one fixed zone, under its current name.
     * Without this, a computer set to the legacy name "Asia/Calcutta" makes Java send that name
     * to PostgreSQL 18, which only knows "Asia/Kolkata" and refuses the connection.
     * Runs when the class loads, before any database connection is opened (app and tests).
     */
    static {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"));
    }

    public static void main(String[] args) {
        SpringApplication.run(PramanQuantApplication.class, args);
    }
}
