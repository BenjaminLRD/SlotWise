/**
 * Thymeleaf user interface. A composition layer: page controllers here call the services of the functional
 * modules (identity, organization, ...) and never touch repositories or entities directly. Authorization is
 * enforced by those services, so nothing in this package is trusted to decide who may do what.
 */
package com.slotwise.web;
