package dev.pramanquant;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;

@SpringBootTest
@Import(TestcontainersConfig.class)
class PramanQuantApplicationIT {

    @Autowired ApplicationContext context;

    @Test
    void contextStartsAgainstRealPostgres() {
        assertThat(context.getId()).isNotBlank();
    }
}
