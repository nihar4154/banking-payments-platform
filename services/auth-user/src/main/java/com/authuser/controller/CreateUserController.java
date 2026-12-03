package com.authuser.controller;

import com.authuser.dto.CreateUserRequest;
import com.authuser.service.Auth0UserService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
public class CreateUserController {
  private final Auth0UserService users;

  public CreateUserController(Auth0UserService users) {
    this.users = users;
  }

  @PostMapping("/api/v1/iam/users")
  @PreAuthorize("hasAuthority('SCOPE_admin:users.write')")
  public JsonNode createUser(@Valid @RequestBody CreateUserRequest request) {
    return users.createDbUser(request);
  }
}
