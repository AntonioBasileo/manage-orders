package it.manage.orders.service;

import it.auth.security.starter.service.AuthService;
import it.manage.orders.dto.OrderDTO;
import it.manage.orders.entity.ManageOrdersUser;
import it.manage.orders.entity.Order;
import it.manage.orders.entity.Product;
import it.manage.orders.mapper.OrderMapper;
import it.manage.orders.repository.OrderRepository;
import it.manage.orders.repository.ProductRepository;
import it.manage.orders.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderServiceTest {

    private final OrderRepository orderRepository = mock(OrderRepository.class);
    private final OrderMapper orderMapper = mock(OrderMapper.class);
    private final ProductRepository productRepository = mock(ProductRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);

    @SuppressWarnings("unchecked")
    private final OrderService service = new OrderService(mock(AuthService.class), orderRepository, orderMapper,
            productRepository, userRepository, mock(KafkaTemplate.class));

    @Test
    void shouldDecrementTheStockAndSaveTheOrder() {
        var stored = product(5L);
        var order = givenOrder(2L, stored);

        service.saveOrder(dto(), "key");

        assertThat(stored.getDiscount()).isEqualTo(3L);
        verify(orderRepository).save(order);
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, 1L})
    void shouldRejectAnOrderExceedingTheStock(long stock) {
        var order = givenOrder(2L, product(stock));

        assertThatThrownBy(() -> service.saveOrder(dto(), "key")).isInstanceOf(IllegalArgumentException.class);
        verify(orderRepository, never()).save(order);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {0L, -3L})
    void shouldRejectANonPositiveQuantity(Long quantity) {
        var stored = product(5L);
        var order = givenOrder(quantity, stored);

        assertThatThrownBy(() -> service.saveOrder(dto(), "key"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid quantity for product P1");
        assertThat(stored.getDiscount()).isEqualTo(5L);
        verify(orderRepository, never()).save(order);
    }

    @Test
    void shouldReportTheRemainingStock() {
        givenOrder(2L, product(1L));

        assertThatThrownBy(() -> service.saveOrder(dto(), "key")).hasMessage("Product P1 has only 1 left in stock");
    }

    @Test
    void shouldIgnoreTheIdSentByTheClient() {
        var order = givenOrder(1L, product(5L));
        order.setId(42L);

        service.saveOrder(dto(), "key");

        assertThat(order.getId()).isNull();
    }

    @Test
    void shouldFailWhenTheUserDoesNotExist() {
        when(orderMapper.toEntity(dto())).thenReturn(new Order());
        doReturn(Optional.empty()).when(userRepository).findByUsername("mario");

        assertThatThrownBy(() -> service.saveOrder(dto(), "key")).isInstanceOf(NoSuchElementException.class);
    }

    private Order givenOrder(Long quantity, Product stored) {
        var requested = product(null);
        requested.setQuantity(quantity);
        var order = new Order();
        order.setProducts(Set.of(requested));
        when(orderMapper.toEntity(dto())).thenReturn(order);
        doReturn(Optional.of(new ManageOrdersUser())).when(userRepository).findByUsername("mario");
        when(productRepository.findWithLockByCode("P1")).thenReturn(Optional.of(stored));
        return order;
    }

    private static OrderDTO dto() {
        var dto = new OrderDTO();
        dto.setUsername("mario");
        return dto;
    }

    private static Product product(Long stock) {
        var product = new Product();
        product.setCode("P1");
        product.setDiscount(stock);
        product.setPrice(java.math.BigDecimal.ONE);
        return product;
    }
}
