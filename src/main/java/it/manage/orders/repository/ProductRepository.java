package it.manage.orders.repository;

import it.manage.orders.entity.Product;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ProductRepository extends JpaRepository<Product, Long> {
    Optional<Product> findByCode(String code);

    /**
     * Legge il prodotto bloccandone la riga fino al termine della transazione, per non perdere
     * aggiornamenti concorrenti delle scorte.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Product> findWithLockByCode(String code);
}
