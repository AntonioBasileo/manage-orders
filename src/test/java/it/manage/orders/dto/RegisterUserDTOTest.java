package it.manage.orders.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class RegisterUserDTOTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();

    @AfterAll
    static void close() {
        FACTORY.close();
    }

    // 72 byte esatti con caratteri da 1, 2 e 4 byte
    static Stream<String> passwordsAtTheLimit() {
        return Stream.of("p".repeat(72), "\u00e8".repeat(36), "\uD83D\uDE00".repeat(18));
    }

    static Stream<String> passwordsOverTheLimit() {
        return passwordsAtTheLimit().map(password -> password + "p")
                // 37 caratteri, 74 byte: un limite sui caratteri non basterebbe
                .flatMap(password -> Stream.of(password, "\u00e8".repeat(37)));
    }

    @ParameterizedTest
    @MethodSource("passwordsAtTheLimit")
    void shouldAcceptAPasswordThatBCryptCanEncode(String password) {
        assertThat(validate(password)).isEmpty();
        assertThat(new BCryptPasswordEncoder(4).encode(password)).isNotBlank();
    }

    @ParameterizedTest
    @MethodSource("passwordsOverTheLimit")
    void shouldRejectAPasswordOverTheLimitWithoutExposingIt(String password) {
        assertThat(validate(password)).singleElement().satisfies(violation -> {
            assertThat(violation.getMessage()).isEqualTo("La password supera i 72 byte");
            assertThat(violation.getInvalidValue()).isEqualTo(false);
        });
    }

    @Test
    void shouldReportOnlyTheMissingPassword() {
        assertThat(validate(null)).singleElement()
                .satisfies(violation -> assertThat(violation.getPropertyPath()).hasToString("password"));
    }

    private static Set<ConstraintViolation<RegisterUserDTO>> validate(String password) {
        var user = new RegisterUserDTO();
        user.setUsername("mario");
        user.setPassword(password);
        return FACTORY.getValidator().validate(user);
    }
}
