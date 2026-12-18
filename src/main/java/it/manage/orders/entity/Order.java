package it.manage.orders.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Set;

@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "orders",
        uniqueConstraints = @UniqueConstraint(name = "uk_orders_order_key", columnNames = "order_key"))
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "order_product",
            joinColumns = @JoinColumn(name = "order_id"),
            inverseJoinColumns = @JoinColumn(name = "product_id")
    )
    private Set<Product> products;

    @JoinColumn(name = "user_id")
    @ManyToOne(fetch = FetchType.LAZY)
    private ManageOrdersUser manageOrdersUser;

    /** Chiave del messaggio Kafka che ha generato l'ordine: impedisce di salvarlo due volte. */
    @Column(name = "order_key")
    private String orderKey;

    private String status;

    private Integer vat;

    private BigDecimal totalAmount;

    @CreationTimestamp
    private LocalDateTime creationDate;

    @PreUpdate
    @PrePersist
    private void calculateTotalAmount() {
        if (products != null && !products.isEmpty()) {
            this.totalAmount = products.stream()
                    .map(product ->
                            product.getPrice()
                                    .multiply(BigDecimal.valueOf(product.getQuantity())))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        } else {
            this.totalAmount = BigDecimal.ZERO;
        }
    }
}
