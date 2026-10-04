package dev.pramanquant.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Failures collected by batch jobs in one run. A job records its failed files here instead of stopping the run,
 * so later independent jobs (such as the universe build) still run; the run then ends with an error listing them.
 */
@Component
public class BatchFailures {

    private final List<String> failures = Collections.synchronizedList(new ArrayList<>());

    public void add(String job, List<String> jobFailures) {
        jobFailures.forEach(f -> failures.add(job + ": " + f));
    }

    public List<String> all() {
        return List.copyOf(failures);
    }
}
