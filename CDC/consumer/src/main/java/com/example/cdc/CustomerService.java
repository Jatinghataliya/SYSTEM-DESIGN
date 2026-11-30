package com.example.cdc;

import java.util.List;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class CustomerService {

    private final CustomerRepository customerRepository;

    public CustomerService(CustomerRepository customerRepository) {
        this.customerRepository = customerRepository;
    }

    public List<Customer> getCustomers() {
        return customerRepository.findAll(Sort.by(Sort.Direction.ASC, "id"));
    }

    public Customer getCustomer(long id) {
        return customerRepository.findById(id)
                .orElseThrow(() -> new CustomerNotFoundException(id));
    }

    @Transactional
    public Customer createCustomer(String name, String email) {
        if (customerRepository.existsByEmail(email)) {
            throw new CustomerEmailAlreadyExistsException();
        }
        return customerRepository.save(new Customer(name, email));
    }

    @Transactional
    public Customer updateCustomer(long id, String name, String email) {
        Customer customer = getCustomer(id);
        if (customerRepository.existsByEmailAndIdNot(email, id)) {
            throw new CustomerEmailAlreadyExistsException();
        }
        customer.setName(name);
        customer.setEmail(email);
        return customerRepository.save(customer);
    }

    @Transactional
    public void deleteCustomer(long id) {
        customerRepository.delete(getCustomer(id));
    }
}
