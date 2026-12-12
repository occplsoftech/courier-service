package com.courier.modules.vendorbilling.domain;

/** How an add-on's amount is worked out. Percentages are entered as percent (18 means 18%). */
public enum AddonCalc { PER_LR, PER_BOX, PER_KG, PCT_OF_FREIGHT, PCT_OF_VALUE, PER_ATTEMPT, PER_DAY, PER_PICKUP }
