package in.kairo.apigateway.management.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HealthServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    private HealthService healthService;

    @BeforeEach
    void setUp() {
        healthService = new HealthService(jdbcTemplate);
    }

    @Test
    void getHealth_returnsUp_whenDatabaseQueryReturnsOne() {
        when(jdbcTemplate.queryForObject("SELECT 1", Integer.class)).thenReturn(1);

        String status = healthService.getHealth();

        assertThat(status).isEqualTo("UP");
    }

    @Test
    void getHealth_returnsDown_whenDatabaseQueryReturnsNull() {
        when(jdbcTemplate.queryForObject("SELECT 1", Integer.class)).thenReturn(null);

        String status = healthService.getHealth();

        assertThat(status).isEqualTo("DOWN");
    }

    @Test
    void getHealth_returnsDown_whenDatabaseQueryReturnsUnexpectedValue() {
        when(jdbcTemplate.queryForObject("SELECT 1", Integer.class)).thenReturn(0);

        String status = healthService.getHealth();

        assertThat(status).isEqualTo("DOWN");
    }

    @Test
    void getHealth_returnsDown_whenDatabaseQueryThrowsException() {
        when(jdbcTemplate.queryForObject("SELECT 1", Integer.class))
                .thenThrow(new RuntimeException("Connection refused"));

        String status = healthService.getHealth();

        assertThat(status).isEqualTo("DOWN");
    }
}
