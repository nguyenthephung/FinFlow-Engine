package io.finflow.payment.application;

import io.finflow.payment.config.EodReconProperties;
import io.finflow.payment.domain.CoreUnavailableException;
import io.finflow.payment.domain.ReconExceptionType;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferStatus;
import io.finflow.payment.infrastructure.CoreBankingClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EodReconciliationServiceTest {

    private static final LocalDate RECON_DATE = LocalDate.of(2026, 12, 6);
    private static final Instant FIXED_NOW = Instant.parse("2026-12-06T17:05:00Z");

    private CoreBankingClient coreBankingClient;
    private EodReconciliationTxService txService;
    private SimpleMeterRegistry meterRegistry;
    private EodReconciliationService service;

    @BeforeEach
    void setUp() {
        coreBankingClient = mock(CoreBankingClient.class);
        txService = mock(EodReconciliationTxService.class);
        meterRegistry = new SimpleMeterRegistry();
        EodReconProperties props = new EodReconProperties(true, "0 5 0 * * *", 500);
        service = new EodReconciliationService(
                coreBankingClient,
                txService,
                props,
                meterRegistry,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @SuppressWarnings("unchecked")
    @Test
    void runForDate_fourDiscrepancyTypesAndNormalFailed_detectsAllAccurately() {
        Transfer tMatched = mockTransfer("01JEX5K9000000000000000001", TransferStatus.SUCCESS, "1000000.00", "CORE-1");
        Transfer tNormalFailed = mockTransfer("01JEX5K9000000000000000002", TransferStatus.FAILED, "500000.00", null);
        Transfer tMissingInCore = mockTransfer("01JEX5K9000000000000000003", TransferStatus.SUCCESS, "750000.00", "CORE-3");
        Transfer tAmountMismatch = mockTransfer("01JEX5K9000000000000000004", TransferStatus.SUCCESS, "1000000.00", "CORE-4");
        Transfer tStatusMismatch = mockTransfer("01JEX5K9000000000000000005", TransferStatus.FAILED, "200000.00", null);

        CoreBankingClient.CoreStatementEntry cMatched = coreEntry("01JEX5K9000000000000000001", "CORE-1", "1000000.00", "POSTED");
        CoreBankingClient.CoreStatementEntry cMissingInPayment = coreEntry("01JEX5K9000000000000000006", "CORE-6", "300000.00", "POSTED");
        CoreBankingClient.CoreStatementEntry cAmountMismatch = coreEntry("01JEX5K9000000000000000004", "CORE-4", "1200000.00", "POSTED");
        CoreBankingClient.CoreStatementEntry cStatusMismatch = coreEntry("01JEX5K9000000000000000005", "CORE-5", "200000.00", "POSTED");

        when(coreBankingClient.fetchStatements(RECON_DATE, 0, 500)).thenReturn(
                new CoreBankingClient.CoreStatementPage(
                        RECON_DATE, "VND", 4, new BigDecimal("2700000.00"), 0, 500, false,
                        List.of(cMatched, cMissingInPayment, cAmountMismatch, cStatusMismatch)
                )
        );
        when(txService.loadTransfersForDate(RECON_DATE)).thenReturn(
                List.of(tMatched, tNormalFailed, tMissingInCore, tAmountMismatch, tStatusMismatch)
        );
        when(txService.loadTransfersByIds(List.of("01JEX5K9000000000000000006"))).thenReturn(Map.of());
        when(txService.persistExceptionsAndAudit(
                eq(RECON_DATE), eq("ops-1"), eq(5), eq(4), eq(1), any(), any(), eq(FIXED_NOW)
        )).thenReturn(4);

        EodReconciliationSummary summary = service.runForDate(RECON_DATE, "ops-1");

        assertThat(summary.reconDate()).isEqualTo(RECON_DATE);
        assertThat(summary.paymentTransfersChecked()).isEqualTo(5);
        assertThat(summary.coreEntriesChecked()).isEqualTo(4);
        assertThat(summary.matchedCount()).isEqualTo(1);
        assertThat(summary.exceptionsDetected()).isEqualTo(4);
        assertThat(summary.newExceptionsRecorded()).isEqualTo(4);
        assertThat(summary.breakdown())
                .containsEntry("MISSING_IN_CORE", 1)
                .containsEntry("MISSING_IN_PAYMENT", 1)
                .containsEntry("AMOUNT_MISMATCH", 1)
                .containsEntry("STATUS_MISMATCH", 1);

        ArgumentCaptor<List<DetectedReconException>> captor = ArgumentCaptor.forClass(List.class);
        verify(txService).persistExceptionsAndAudit(
                eq(RECON_DATE), eq("ops-1"), eq(5), eq(4), eq(1), captor.capture(), any(), eq(FIXED_NOW)
        );
        assertThat(captor.getValue())
                .extracting(DetectedReconException::transferId, DetectedReconException::type)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("01JEX5K9000000000000000003", ReconExceptionType.MISSING_IN_CORE),
                        org.assertj.core.groups.Tuple.tuple("01JEX5K9000000000000000006", ReconExceptionType.MISSING_IN_PAYMENT),
                        org.assertj.core.groups.Tuple.tuple("01JEX5K9000000000000000004", ReconExceptionType.AMOUNT_MISMATCH),
                        org.assertj.core.groups.Tuple.tuple("01JEX5K9000000000000000005", ReconExceptionType.STATUS_MISMATCH)
                );
    }

    @Test
    void runForDate_midnightBoundaryTransfer_notFlaggedAsMissingInPayment() {
        Transfer prevDayTransfer = mockTransfer("01JEX5K9000000000000000099", TransferStatus.SUCCESS, "400000.00", "CORE-99");
        CoreBankingClient.CoreStatementEntry coreNextDay = coreEntry("01JEX5K9000000000000000099", "CORE-99", "400000.00", "POSTED");

        when(coreBankingClient.fetchStatements(RECON_DATE, 0, 500)).thenReturn(
                new CoreBankingClient.CoreStatementPage(
                        RECON_DATE, "VND", 1, new BigDecimal("400000.00"), 0, 500, false,
                        List.of(coreNextDay)
                )
        );
        when(txService.loadTransfersForDate(RECON_DATE)).thenReturn(List.of());
        when(txService.loadTransfersByIds(List.of("01JEX5K9000000000000000099")))
                .thenReturn(Map.of("01JEX5K9000000000000000099", prevDayTransfer));
        when(txService.persistExceptionsAndAudit(
                eq(RECON_DATE), eq("MANUAL_TRIGGER"), eq(0), eq(1), eq(1), eq(List.of()), any(), eq(FIXED_NOW)
        )).thenReturn(0);

        EodReconciliationSummary summary = service.runForDate(RECON_DATE, null);

        assertThat(summary.matchedCount()).isEqualTo(1);
        assertThat(summary.exceptionsDetected()).isEqualTo(0);
    }

    @Test
    void runForDate_coreUnavailable_failsCleanlyWithoutPersistingExceptions() {
        when(coreBankingClient.fetchStatements(RECON_DATE, 0, 500))
                .thenThrow(new CoreUnavailableException("Core Banking returned HTTP 503", null));

        assertThatThrownBy(() -> service.runForDate(RECON_DATE, "ops-1"))
                .isInstanceOf(CoreUnavailableException.class);

        verify(txService, never()).persistExceptionsAndAudit(any(), any(), anyInt(), anyInt(), anyInt(), any(), any(), any());
    }

    private Transfer mockTransfer(String id, TransferStatus status, String amount, String coreTxnId) {
        Transfer t = mock(Transfer.class);
        when(t.getId()).thenReturn(id);
        when(t.getStatus()).thenReturn(status);
        when(t.getAmount()).thenReturn(new BigDecimal(amount));
        when(t.getCoreTxnId()).thenReturn(coreTxnId);
        return t;
    }

    private CoreBankingClient.CoreStatementEntry coreEntry(
            String externalRef,
            String coreTxnId,
            String amount,
            String status
    ) {
        return new CoreBankingClient.CoreStatementEntry(
                externalRef,
                coreTxnId,
                "1000000001",
                "1000000002",
                new BigDecimal(amount),
                "VND",
                status,
                FIXED_NOW
        );
    }
}
