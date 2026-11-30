package com.example.cdc;

class CustomerNotFoundException extends RuntimeException {

    CustomerNotFoundException(long id) {
        super("Customer " + id + " was not found");
    }
}

class CustomerEmailAlreadyExistsException extends RuntimeException {

    CustomerEmailAlreadyExistsException() {
        super("A customer with this email already exists.");
    }
}
