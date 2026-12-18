package it.manage.orders.mapper;

import it.manage.orders.dto.OrderDTO;
import it.manage.orders.entity.Order;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.util.List;

@Mapper(componentModel = "spring", uses = ProductMapper.class)
public interface OrderMapper {
    OrderDTO toDto(Order order);

    @Mapping(target = "orderKey", ignore = true)
    Order toEntity(OrderDTO orderDTO);

    List<OrderDTO> toDto(List<Order> order);

    List<Order> toEntity(List<OrderDTO> orderDTO);
}
