package com.engineerbiz.common.security;

import com.engineerbiz.audit.service.AuditLogService;
import com.engineerbiz.client.dto.ClientResponse;
import com.engineerbiz.client.dto.UpdateClientRequest;
import com.engineerbiz.client.entity.Client;
import com.engineerbiz.client.enums.ClientStatus;
import com.engineerbiz.client.enums.ClientType;
import com.engineerbiz.client.mapper.ClientMapper;
import com.engineerbiz.client.repository.ClientRepository;
import com.engineerbiz.client.service.impl.ClientServiceImpl;
import com.engineerbiz.common.exception.BusinessRuleException;
import com.engineerbiz.common.exception.UnauthorizedOperationException;
import com.engineerbiz.contract.entity.Contract;
import com.engineerbiz.contract.entity.ContractAmendment;
import com.engineerbiz.contract.enums.AmendmentStatus;
import com.engineerbiz.contract.enums.ContractStatus;
import com.engineerbiz.contract.mapper.ContractMapper;
import com.engineerbiz.contract.repository.ContractAmendmentRepository;
import com.engineerbiz.contract.repository.ContractRepository;
import com.engineerbiz.contract.service.impl.ContractServiceImpl;
import com.engineerbiz.finance.dto.RecordPaymentRequest;
import com.engineerbiz.finance.entity.Expense;
import com.engineerbiz.finance.entity.Invoice;
import com.engineerbiz.finance.enums.ExpenseStatus;
import com.engineerbiz.finance.enums.InvoiceStatus;
import com.engineerbiz.finance.enums.PaymentMethod;
import com.engineerbiz.finance.mapper.ExpenseMapper;
import com.engineerbiz.finance.mapper.InvoiceMapper;
import com.engineerbiz.finance.repository.ExpenseRepository;
import com.engineerbiz.finance.repository.InvoiceRepository;
import com.engineerbiz.finance.repository.PaymentRepository;
import com.engineerbiz.finance.service.impl.ExpenseServiceImpl;
import com.engineerbiz.finance.service.impl.InvoiceServiceImpl;
import com.engineerbiz.identity.dto.ChangePasswordRequest;
import com.engineerbiz.identity.entity.User;
import com.engineerbiz.identity.enums.UserRole;
import com.engineerbiz.identity.enums.UserStatus;
import com.engineerbiz.identity.mapper.UserMapper;
import com.engineerbiz.identity.repository.PermissionRepository;
import com.engineerbiz.identity.repository.RefreshTokenRepository;
import com.engineerbiz.identity.repository.UserPermissionRepository;
import com.engineerbiz.identity.repository.UserRepository;
import com.engineerbiz.identity.service.impl.UserServiceImpl;
import com.engineerbiz.inventory.dto.AssignEquipmentRequest;
import com.engineerbiz.inventory.entity.Equipment;
import com.engineerbiz.inventory.enums.EquipmentStatus;
import com.engineerbiz.inventory.mapper.EquipmentMapper;
import com.engineerbiz.inventory.repository.EquipmentRepository;
import com.engineerbiz.inventory.service.impl.EquipmentServiceImpl;
import com.engineerbiz.notification.entity.Notification;
import com.engineerbiz.notification.mapper.NotificationMapper;
import com.engineerbiz.notification.repository.NotificationRepository;
import com.engineerbiz.notification.service.impl.NotificationServiceImpl;
import com.engineerbiz.project.entity.Project;
import com.engineerbiz.project.repository.ProjectRepository;
import com.engineerbiz.quotation.repository.QuotationRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Phase 2 IDOR, Authorization Hierarchy, and Domain Invariant Tests")
class Phase2DomainHardeningTest {

    @Mock private NotificationRepository notificationRepository;
    @Mock private UserRepository userRepository;
    @Mock private NotificationMapper notificationMapper;

    @Mock private PermissionRepository permissionRepository;
    @Mock private UserPermissionRepository userPermissionRepository;
    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private UserMapper userMapper;
    @Mock private AuditLogService auditLogService;

    @Mock private InvoiceRepository invoiceRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private ProjectRepository projectRepository;
    @Mock private ContractRepository contractRepository;
    @Mock private InvoiceMapper invoiceMapper;

    @Mock private ExpenseRepository expenseRepository;
    @Mock private ExpenseMapper expenseMapper;

    @Mock private EquipmentRepository equipmentRepository;
    @Mock private EquipmentMapper equipmentMapper;

    @Mock private ContractAmendmentRepository amendmentRepository;
    @Mock private QuotationRepository quotationRepository;
    @Mock private ContractMapper contractMapper;

    @Mock private ClientRepository clientRepository;
    @Mock private ClientMapper clientMapper;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("NotificationServiceImpl must reject IDOR attempt when another user marks notification read")
    void testNotificationMarkAsReadIdorRejected() {
        NotificationServiceImpl service = new NotificationServiceImpl(notificationRepository, userRepository, notificationMapper);

        UUID ownerId = UUID.randomUUID();
        UUID attackerId = UUID.randomUUID();
        UUID notifId = UUID.randomUUID();

        User owner = new User();
        owner.setId(ownerId);

        Notification notification = new Notification();
        notification.setId(notifId);
        notification.setRecipient(owner);
        notification.setIsRead(false);

        when(notificationRepository.findById(notifId)).thenReturn(Optional.of(notification));

        assertThatThrownBy(() -> service.markAsRead(notifId, attackerId))
                .isInstanceOf(UnauthorizedOperationException.class);
        assertThat(notification.getIsRead()).isFalse();
    }

    @Test
    @DisplayName("UserServiceImpl must reject changing another user's password (IDOR)")
    void testChangePasswordIdorRejected() {
        UserServiceImpl service = new UserServiceImpl(
                userRepository, permissionRepository, userPermissionRepository,
                refreshTokenRepository, passwordEncoder, userMapper, auditLogService);

        UUID targetUserId = UUID.randomUUID();
        UUID otherActorId = UUID.randomUUID();
        ChangePasswordRequest req = new ChangePasswordRequest("OldPass123!", "NewPass456!");

        assertThatThrownBy(() -> service.changePassword(targetUserId, req, otherActorId, "127.0.0.1", "JUnit"))
                .isInstanceOf(UnauthorizedOperationException.class);
    }

    @Test
    @DisplayName("UserServiceImpl must reject ADMIN attempting to deactivate SUPER_ADMIN and reject self-deactivation")
    void testDeactivateUserHierarchyAndSelfGuard() {
        UserServiceImpl service = new UserServiceImpl(
                userRepository, permissionRepository, userPermissionRepository,
                refreshTokenRepository, passwordEncoder, userMapper, auditLogService);

        UUID superAdminId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();

        User superAdmin = new User();
        superAdmin.setId(superAdminId);
        superAdmin.setEmail("super@engineerbiz.com");
        superAdmin.setRole(UserRole.SUPER_ADMIN);
        superAdmin.setStatus(UserStatus.ACTIVE);

        User admin = new User();
        admin.setId(adminId);
        admin.setEmail("admin@engineerbiz.com");
        admin.setRole(UserRole.ADMIN);
        admin.setStatus(UserStatus.ACTIVE);

        when(userRepository.findById(superAdminId)).thenReturn(Optional.of(superAdmin));
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));

        assertThatThrownBy(() -> service.deactivateUser(superAdminId, adminId, "127.0.0.1", "JUnit"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("other administrators");

        assertThatThrownBy(() -> service.deactivateUser(adminId, adminId, "127.0.0.1", "JUnit"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("own account");
    }

    @Test
    @DisplayName("InvoiceServiceImpl must reject payment whose currency does not match invoice currency")
    void testRecordPaymentCurrencyMismatchRejected() {
        InvoiceServiceImpl service = new InvoiceServiceImpl(
                invoiceRepository, paymentRepository, projectRepository, contractRepository, invoiceMapper);

        UUID invoiceId = UUID.randomUUID();
        Invoice invoice = new Invoice();
        invoice.setId(invoiceId);
        invoice.setStatus(InvoiceStatus.ISSUED);
        invoice.setCurrency("USD");
        invoice.setTotalAmount(new BigDecimal("1000.00"));
        invoice.setPaidAmount(BigDecimal.ZERO);
        invoice.setBalanceDue(new BigDecimal("1000.00"));

        when(invoiceRepository.findById(invoiceId)).thenReturn(Optional.of(invoice));

        RecordPaymentRequest request = new RecordPaymentRequest(
                LocalDate.now(), new BigDecimal("500.00"), "KHR",
                null, PaymentMethod.BANK_TRANSFER, "TXN-1", "RCP-1", null
        );

        assertThatThrownBy(() -> service.recordPayment(invoiceId, request, UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("currency");
    }

    @Test
    @DisplayName("ExpenseServiceImpl must reject self-approval of expense claims")
    void testExpenseSelfApprovalRejected() {
        ExpenseServiceImpl service = new ExpenseServiceImpl(expenseRepository, projectRepository, expenseMapper);

        UUID expenseId = UUID.randomUUID();
        UUID claimantId = UUID.randomUUID();

        Expense expense = new Expense();
        expense.setId(expenseId);
        expense.setStatus(ExpenseStatus.SUBMITTED);
        expense.setClaimedBy(claimantId);

        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));

        assertThatThrownBy(() -> service.approveExpense(expenseId, claimantId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("own expense");
    }

    @Test
    @DisplayName("EquipmentServiceImpl must reject deploying equipment that is already deployed")
    void testEquipmentAlreadyDeployedRejected() {
        EquipmentServiceImpl service = new EquipmentServiceImpl(equipmentRepository, projectRepository, equipmentMapper);

        UUID equipmentId = UUID.randomUUID();
        Equipment equipment = new Equipment();
        equipment.setId(equipmentId);
        equipment.setAssetCode("EQP-0001");
        equipment.setStatus(EquipmentStatus.DEPLOYED_ON_SITE);

        when(equipmentRepository.findById(equipmentId)).thenReturn(Optional.of(equipment));

        assertThatThrownBy(() -> service.assignToProject(equipmentId, new AssignEquipmentRequest(UUID.randomUUID())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("AVAILABLE_IN_YARD");
    }

    @Test
    @DisplayName("ContractServiceImpl.approveAmendment recalculates retention and handles null completionDate safely")
    void testApproveAmendmentRecalculatesRetentionAndNullSafeCompletionDate() {
        ContractServiceImpl service = new ContractServiceImpl(
                contractRepository, amendmentRepository, projectRepository, quotationRepository, contractMapper);

        UUID projectId = UUID.randomUUID();
        UUID contractId = UUID.randomUUID();
        UUID amendmentId = UUID.randomUUID();

        Project project = new Project();
        project.setId(projectId);

        Contract contract = new Contract();
        contract.setId(contractId);
        contract.setContractNumber("CTR-2026-0001");
        contract.setProject(project);
        contract.setStatus(ContractStatus.ACTIVE);
        contract.setOriginalValue(new BigDecimal("100000.00"));
        contract.setRevisedValue(new BigDecimal("100000.00"));
        contract.setRetentionPercentage(new BigDecimal("5.00"));
        contract.setRetentionAmount(new BigDecimal("5000.00"));
        contract.setCompletionDate(null);

        ContractAmendment amendment = new ContractAmendment();
        amendment.setId(amendmentId);
        amendment.setContract(contract);
        amendment.setAmendmentNumber("VO-CTR-2026-0001-01");
        amendment.setStatus(AmendmentStatus.PROPOSED);
        amendment.setAmountAdjustment(new BigDecimal("20000.00"));
        amendment.setDaysExtension(15);
        amendment.setCreatedBy(UUID.randomUUID());

        when(contractRepository.findById(contractId)).thenReturn(Optional.of(contract));
        when(amendmentRepository.findById(amendmentId)).thenReturn(Optional.of(amendment));
        when(amendmentRepository.save(any(ContractAmendment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(contractRepository.save(any(Contract.class))).thenAnswer(inv -> inv.getArgument(0));
        when(contractRepository.findByProjectIdOrderByCreatedAtDesc(projectId)).thenReturn(List.of(contract));

        service.approveAmendment(contractId, amendmentId, UUID.randomUUID());

        assertThat(contract.getRevisedValue()).isEqualByComparingTo("120000.00");
        assertThat(contract.getRetentionAmount()).isEqualByComparingTo("6000.00");
        assertThat(project.getContractValue()).isEqualByComparingTo("120000.00");
    }

    @Test
    @DisplayName("ClientServiceImpl.updateClient handles null existing primaryContactPhone without NPE")
    void testUpdateClientNullExistingPhoneSafe() {
        ClientServiceImpl service = new ClientServiceImpl(clientRepository, clientMapper);

        UUID clientId = UUID.randomUUID();
        Client client = new Client();
        client.setId(clientId);
        client.setClientCode("CLT-2026-0001");
        client.setPrimaryContactPhone(null);

        UpdateClientRequest req = new UpdateClientRequest(
                "Acme Engineering", null, ClientType.CORPORATE, ClientStatus.ACTIVE,
                null, "John Doe", "john@acme.com", "+85512345678",
                "Street 1", "Phnom Penh", 30, BigDecimal.ZERO, null
        );

        when(clientRepository.findById(clientId)).thenReturn(Optional.of(client));
        when(clientRepository.existsByPrimaryContactPhone("+85512345678")).thenReturn(false);
        when(clientRepository.save(client)).thenReturn(client);
        when(clientMapper.toResponse(client)).thenReturn(mock(ClientResponse.class));

        ClientResponse response = service.updateClient(clientId, req);
        assertThat(response).isNotNull();
    }
}
