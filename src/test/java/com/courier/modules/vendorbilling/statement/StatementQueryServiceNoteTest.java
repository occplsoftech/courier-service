package com.courier.modules.vendorbilling.statement;

import com.courier.modules.vendorbilling.domain.AdjustmentNote;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.CostLine;
import com.courier.modules.vendorbilling.domain.CostLineRepository;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/** Reading adjustment notes: a note raised by hand has no cost line, one that settles a dispute has. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StatementQueryServiceNoteTest {

    private final UUID company = UUID.randomUUID();
    private final UUID partnerId = UUID.randomUUID();
    private final UUID noteId = UUID.randomUUID();

    @Mock AdjustmentNoteService noteService;
    @Mock BillingPartnerRepository partners;
    @Mock CostLineRepository lines;
    @InjectMocks StatementQueryService service;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(company);
        BillingPartner p = new BillingPartner();
        p.setId(partnerId);
        p.setName("Pune Express");
        when(partners.findAllInCompany(company)).thenReturn(List.of(p));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private AdjustmentNote note(UUID costLineId) {
        AdjustmentNote n = new AdjustmentNote();
        n.setId(noteId);
        n.setNoteNo("DN2612-0001");
        n.setPartnerId(partnerId);
        n.setCostLineId(costLineId);
        return n;
    }

    @Test
    void opensANoteWithNoCostLine() {
        when(noteService.read(noteId)).thenReturn(note(null));

        StatementQueryService.NoteRow r = service.note(noteId);

        assertThat(r.noteNo()).isEqualTo("DN2612-0001");
        assertThat(r.lineRef()).isNull();
    }

    @Test
    void listsNotesWhenNoneHasACostLine() {
        when(noteService.search(any(), any(), any())).thenReturn(new PageImpl<>(List.of(note(null)), PageRequest.of(0, 25), 1));

        assertThat(service.notes(partnerId, null, PageRequest.of(0, 25)).getContent())
                .singleElement().satisfies(r -> assertThat(r.lineRef()).isNull());
    }

    @Test
    void stillNamesTheCostLineWhenThereIsOne() {
        UUID lineId = UUID.randomUUID();
        CostLine l = new CostLine();
        l.setId(lineId);
        l.setUnitRef("26120002");
        when(lines.findAllWithin(eq(company), any())).thenReturn(List.of(l));
        when(noteService.read(noteId)).thenReturn(note(lineId));

        assertThat(service.note(noteId).lineRef()).isEqualTo("26120002");
    }
}
