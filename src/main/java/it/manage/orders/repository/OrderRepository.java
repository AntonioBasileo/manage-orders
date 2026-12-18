package it.manage.orders.repository;

import it.manage.orders.entity.Order;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {

    List<Order> findByManageOrdersUserUsername(String userId);

    boolean existsByOrderKey(String orderKey);
}
