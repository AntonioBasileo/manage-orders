package it.manage.orders.service;

import it.manage.orders.dto.RegisterUserDTO;
import it.manage.orders.entity.ManageOrdersUser;
import it.manage.orders.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.Set;

import static it.manage.orders.utility.Constants.ROLE_USER;

/**
 * Servizio per la registrazione degli utenti.
 * <p>
 * Sostituisce {@code AuthService.registerUser} dello starter di autenticazione, che sovrascrive gli
 * account esistenti, accetta il ruolo dal client e non crea utenti di tipo {@link ManageOrdersUser}.
 *
 * @author Antonio Basileo
 */
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @PersistenceContext
    private EntityManager entityManager;


    /**
     * Registra un nuovo utente con il ruolo {@code ROLE_USER}.
     *
     * @param userData credenziali del nuovo utente
     * @return messaggio di conferma
     * @throws ResponseStatusException con stato 409 se lo username è già in uso
     */
    @Transactional
    public String registerUser(RegisterUserDTO userData) {
        if (userRepository.existsById(userData.getUsername())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already in use");
        }

        ManageOrdersUser user = new ManageOrdersUser();
        user.setUsername(userData.getUsername());
        user.setPassword(passwordEncoder.encode(userData.getPassword()));
        user.setRoles(new HashSet<>(Set.of(ROLE_USER)));

        // persist e non save: deve essere una insert, mai l'aggiornamento di un account esistente
        entityManager.persist(user);

        return "Registrazione avvenuta con successo";
    }
}
