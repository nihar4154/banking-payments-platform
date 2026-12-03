package com.nihar.banking.customer.mapper;

import com.nihar.banking.commons.dto.CustomerResponse;
import com.nihar.banking.customer.dto.CustomerCreatedResponse;
import com.nihar.banking.customer.dto.CustomerRequest;
import com.nihar.banking.customer.dto.UpdateCustomerRequest;
import com.nihar.banking.customer.model.Customer;
import org.mapstruct.BeanMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValuePropertyMappingStrategy;

@Mapper(componentModel = "spring")
public interface CustomerMapper {

  @BeanMapping(ignoreByDefault = true)
  @Mapping(target = "firstName")
  @Mapping(target = "lastName")
  @Mapping(target = "email")
  @Mapping(target = "phone")
  @Mapping(target = "address")
  @Mapping(target = "externalId")
  Customer toEntity(CustomerRequest request);

  CustomerResponse toResponse(Customer customer);

  CustomerCreatedResponse toCreateResponse(Customer customer);

  @BeanMapping(
      ignoreByDefault = true,
      nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
  @Mapping(target = "firstName")
  @Mapping(target = "lastName")
  @Mapping(target = "address")
  @Mapping(target = "phone")
  void updateCustomerFromRequest(UpdateCustomerRequest request, @MappingTarget Customer customer);
}
