package com.example

import com.example.core.model.DeviceValidation
import com.example.core.model.DeviceValidation.ValidationResult
import com.example.core.ports.NoOpActionAuthorizer
import com.example.core.model.SensitiveAction
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceValidationUnitTest {

  @Test
  fun `empty and whitespace-only names are rejected`() {
    assertEquals(
      ValidationResult.Invalid(ValidationResult.Reason.EMPTY),
      DeviceValidation.validateName(""),
    )
    assertEquals(
      ValidationResult.Invalid(ValidationResult.Reason.EMPTY),
      DeviceValidation.validateName("    \t  "),
    )
  }

  @Test
  fun `overlong name above max length is rejected`() {
    val overlong = "A".repeat(DeviceValidation.MAX_NAME_LENGTH + 1)
    assertEquals(
      ValidationResult.Invalid(ValidationResult.Reason.TOO_LONG),
      DeviceValidation.validateName(overlong),
    )
  }

  @Test
  fun `control characters are rejected`() {
    assertEquals(
      ValidationResult.Invalid(ValidationResult.Reason.CONTROL_CHARACTERS),
      DeviceValidation.validateName("Gaming\nPC"),
    )
    assertEquals(
      ValidationResult.Invalid(ValidationResult.Reason.CONTROL_CHARACTERS),
      DeviceValidation.validateName("Bad\u0000Name"),
    )
  }

  @Test
  fun `valid name trims and collapses internal whitespace`() {
    val result = DeviceValidation.validateName("   Shreyansh's   Laptop   ")
    assertEquals(ValidationResult.Valid("Shreyansh's Laptop"), result)
  }

  @Test
  fun `exact max length name is accepted`() {
    val exact = "B".repeat(DeviceValidation.MAX_NAME_LENGTH)
    assertEquals(ValidationResult.Valid(exact), DeviceValidation.validateName(exact))
  }

  @Test
  fun `v01 ActionAuthorizer is transparent pass-through and reports inactive biometrics`() =
    runTest {
      val authorizer = NoOpActionAuthorizer()
      assertFalse(authorizer.isBiometricActive)
      val result = authorizer.authorize(SensitiveAction.REMOVE_DEVICE)
      assertTrue(result is com.example.core.ports.ActionAuthorizer.AuthorizationResult.PermittedPassThrough)
    }
}
