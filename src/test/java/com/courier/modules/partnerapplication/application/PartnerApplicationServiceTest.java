package com.courier.modules.partnerapplication.application;

import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistory;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryAction;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincodeRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PartnerApplicationServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID ID = UUID.randomUUID();

    private final PartnerApplicationRepository applications = mock(PartnerApplicationRepository.class);
    private final PartnerApplicationHistoryRepository history = mock(PartnerApplicationHistoryRepository.class);
    private final PartnerApplicationService service = new PartnerApplicationService(applications,
            mock(PartnerApplicationPincodeRepository.class), history, mock(CompanyUserRepository.class));
    private final PartnerApplication app = new PartnerApplication();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        app.setCompanyId(COMPANY);
        app.setStatus(PartnerApplicationStatus.NEW);
        when(applications.findByIdWithinCompany(ID, COMPANY)).thenReturn(Optional.of(app));
        when(applications.save(any())).thenAnswer(i -> i.getArgument(0));
        when(history.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    @DisplayName("a status change is saved and written to the timeline with from/to")
    void changesStatus() {
        service.changeStatus(ID, PartnerApplicationStatus.CONTACTED, "Called, interested");

        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.CONTACTED);
        ArgumentCaptor<PartnerApplicationHistory> h = ArgumentCaptor.forClass(PartnerApplicationHistory.class);
        verify(history).save(h.capture());
        assertThat(h.getValue().getAction()).isEqualTo(PartnerApplicationHistoryAction.STATUS_CHANGED);
        assertThat(h.getValue().getFromStatus()).isEqualTo(PartnerApplicationStatus.NEW);
        assertThat(h.getValue().getToStatus()).isEqualTo(PartnerApplicationStatus.CONTACTED);
        assertThat(h.getValue().getNote()).isEqualTo("Called, interested");
    }

    @Test
    @DisplayName("rejecting or putting on hold needs a reason")
    void rejectNeedsReason() {
        assertThatThrownBy(() -> service.changeStatus(ID, PartnerApplicationStatus.REJECTED, " "))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("reason");
        assertThatThrownBy(() -> service.changeStatus(ID, PartnerApplicationStatus.ON_HOLD, null))
                .isInstanceOf(BusinessRuleException.class);
        verify(applications, never()).save(any());
    }

    @Test
    @DisplayName("approved is final and nothing goes back to new")
    void transitions() {
        assertThatThrownBy(() -> service.changeStatus(ID, PartnerApplicationStatus.NEW, null)).isInstanceOf(BusinessRuleException.class);
        app.setStatus(PartnerApplicationStatus.APPROVED);
        assertThatThrownBy(() -> service.changeStatus(ID, PartnerApplicationStatus.CONTACTED, null))
                .hasMessageContaining("already approved");
        app.setStatus(PartnerApplicationStatus.REJECTED);
        service.changeStatus(ID, PartnerApplicationStatus.CONTACTED, "Reopened");
        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.CONTACTED);
    }

    @Test
    @DisplayName("another company's application is not found")
    void otherCompany() {
        when(applications.findByIdWithinCompany(ID, COMPANY)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(ID)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("summary lists every status, zero when none")
    void summary() {
        when(applications.countByStatus(COMPANY)).thenReturn(List.<Object[]>of(new Object[]{PartnerApplicationStatus.NEW, 4L}));
        var counts = service.summary();
        assertThat(counts).hasSize(PartnerApplicationStatus.values().length);
        assertThat(counts.get(PartnerApplicationStatus.NEW)).isEqualTo(4L);
        assertThat(counts.get(PartnerApplicationStatus.APPROVED)).isZero();
    }
}
