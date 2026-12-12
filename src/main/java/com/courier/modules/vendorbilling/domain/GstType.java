package com.courier.modules.vendorbilling.domain;

/**
 * How GST works on what a partner bills for one role. {@code NONE}: unregistered, no GST. {@code RCM}: reverse charge,
 * OCCPL pays the GST to the government, so it is shown but never paid to the partner. {@code FORWARD}: the partner
 * charges GST on its invoice and OCCPL pays it to the partner.
 */
public enum GstType { NONE, RCM, FORWARD }
