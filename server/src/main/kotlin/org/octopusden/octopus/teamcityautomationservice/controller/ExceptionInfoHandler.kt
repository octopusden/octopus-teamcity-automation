package org.octopusden.octopus.teamcityautomationservice.controller

import com.fasterxml.jackson.databind.JsonMappingException
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.ErrorResponse
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.TeamcityAutomationServiceErrorCode
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.AlreadyExistsException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.PartiallyCreatedException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.TeamcityAutomationServiceException
import org.octopusden.octopus.teamcityautomationservice.config.RemovedRequestFieldsModule
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.ErrorResponse as SpringErrorResponse

/**
 * Every error body is built from the service's own messages. Messages of foreign exceptions are not
 * returned: they can quote request content or upstream responses.
 */
@RestControllerAdvice
class ExceptionInfoHandler {
    @ExceptionHandler(TeamcityAutomationServiceException::class)
    fun handleServiceException(exception: TeamcityAutomationServiceException): ResponseEntity<ErrorResponse> {
        val status = exception.errorCode.status()
        if (status.is5xxServerError) {
            log.error(exception.message, exception)
        } else {
            log.warn(exception.message)
        }
        val body = when (exception) {
            is AlreadyExistsException ->
                ErrorResponse(
                    exception.errorCode,
                    exception.message.orEmpty(),
                    projectId = exception.projectId,
                    reason = exception.reason,
                )
            is PartiallyCreatedException ->
                ErrorResponse(
                    exception.errorCode,
                    exception.message.orEmpty(),
                    projectId = exception.projectId,
                    buildTypeIds = exception.buildTypeIds,
                )
            else -> ErrorResponse(exception.errorCode, exception.message.orEmpty())
        }
        return ResponseEntity.status(status).body(body)
    }

    @ExceptionHandler(MethodArgumentNotValidException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun handleMethodArgumentNotValid(exception: MethodArgumentNotValidException): ErrorResponse {
        // Field and constraint only: the rejected value is not echoed.
        val message = exception.bindingResult.fieldErrors
            .joinToString("; ") { fieldError -> "${fieldError.field}: ${fieldError.defaultMessage}" }
        log.warn("Invalid request: {}", message)
        return ErrorResponse(TeamcityAutomationServiceErrorCode.VALIDATION, message.ifBlank { "Validation failed" })
    }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun handleMessageNotReadable(exception: HttpMessageNotReadableException): ErrorResponse {
        val removed = exception.cause as? RemovedRequestFieldsModule.RemovedFieldException
        if (removed != null) {
            log.warn("Invalid request: removed field '{}' is present", removed.field)
            return ErrorResponse(TeamcityAutomationServiceErrorCode.VALIDATION, removed.clientMessage())
        }
        val field = (exception.cause as? JsonMappingException)
            ?.path
            ?.joinToString(".") { it.fieldName ?: "[${it.index}]" }
            ?.takeIf { it.isNotEmpty() }
        val message = field?.let { "$it: missing or of the wrong type" } ?: "Malformed request body"
        log.warn("Invalid request: {}", message)
        return ErrorResponse(TeamcityAutomationServiceErrorCode.VALIDATION, message)
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun handleArgumentTypeMismatch(exception: MethodArgumentTypeMismatchException): ErrorResponse {
        // The parameter name only: the rejected value is not echoed.
        val message = "${exception.name}: of the wrong type"
        log.warn("Invalid request: {}", message)
        return ErrorResponse(TeamcityAutomationServiceErrorCode.VALIDATION, message)
    }

    // Method security throws from inside the controller, so the catch-all below would answer 500 first.
    @ExceptionHandler(AccessDeniedException::class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    fun handleAccessDenied(exception: AccessDeniedException): ErrorResponse {
        log.warn("Access denied: {}", exception.javaClass.simpleName)
        val errorCode = TeamcityAutomationServiceErrorCode.FORBIDDEN
        return ErrorResponse(errorCode, errorCode.simpleMessage)
    }

    @ExceptionHandler(Exception::class)
    fun handleException(exception: Exception): ResponseEntity<ErrorResponse> {
        // Spring MVC's own exceptions (unknown path, wrong method or media type, ...) carry their status.
        val status = (exception as? SpringErrorResponse)?.statusCode ?: HttpStatus.INTERNAL_SERVER_ERROR
        if (status.is5xxServerError) {
            log.error(exception.message ?: "Unexpected error", exception)
        } else {
            log.warn("Request failed with {}: {}", status, exception.javaClass.simpleName)
        }
        val errorCode = when {
            status.is5xxServerError -> TeamcityAutomationServiceErrorCode.OTHER
            status.value() == HttpStatus.NOT_FOUND.value() -> TeamcityAutomationServiceErrorCode.NOT_FOUND
            else -> TeamcityAutomationServiceErrorCode.VALIDATION
        }
        val message = if (status.is5xxServerError) {
            errorCode.simpleMessage
        } else {
            // The reason phrase only: the exception message can quote request content.
            HttpStatus.resolve(status.value())?.reasonPhrase ?: errorCode.simpleMessage
        }
        return ResponseEntity.status(status).body(ErrorResponse(errorCode, message))
    }

    private fun TeamcityAutomationServiceErrorCode.status() =
        when (this) {
            TeamcityAutomationServiceErrorCode.VALIDATION -> HttpStatus.BAD_REQUEST
            TeamcityAutomationServiceErrorCode.UNAUTHORIZED -> HttpStatus.UNAUTHORIZED
            TeamcityAutomationServiceErrorCode.FORBIDDEN -> HttpStatus.FORBIDDEN
            TeamcityAutomationServiceErrorCode.NOT_FOUND -> HttpStatus.NOT_FOUND
            TeamcityAutomationServiceErrorCode.ALREADY_EXISTS -> HttpStatus.CONFLICT
            TeamcityAutomationServiceErrorCode.UNSUPPORTED_COMPONENT -> HttpStatus.UNPROCESSABLE_ENTITY
            TeamcityAutomationServiceErrorCode.PARTIALLY_CREATED -> HttpStatus.BAD_GATEWAY
            TeamcityAutomationServiceErrorCode.UPSTREAM_ERROR -> HttpStatus.BAD_GATEWAY
            TeamcityAutomationServiceErrorCode.OTHER -> HttpStatus.INTERNAL_SERVER_ERROR
        }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(ExceptionInfoHandler::class.java)
    }
}
