package it.manage.orders.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.nio.charset.StandardCharsets;

/**
 * Dati di registrazione di un utente. Il ruolo non ne fa parte: lo assegna il server.
 */
@Data
public class RegisterUserDTO {
    private static final int BCRYPT_MAX_BYTES = 72;

    @NotBlank
    @Size(max = 255)
    private String username;

    @NotBlank
    private String password;

    /**
     * BCrypt accetta al massimo 72 byte: il limite è sui byte e non sui caratteri, quindi {@code @Size}
     * non basta. Il vincolo è su un booleano, così la password non finisce nel messaggio di errore.
     */
    @AssertTrue(message = "La password supera i 72 byte")
    public boolean isPasswordWithinBcryptLimit() {
        return password == null || password.getBytes(StandardCharsets.UTF_8).length <= BCRYPT_MAX_BYTES;
    }
}
