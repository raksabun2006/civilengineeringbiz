package com.engineerbiz.contract.service.impl;

import com.engineerbiz.common.exception.BusinessRuleException;
import com.engineerbiz.common.exception.ResourceNotFoundException;
import com.engineerbiz.common.security.SecurityUtils;
import com.engineerbiz.contract.dto.ContractAmendmentResponse;
import com.engineerbiz.contract.dto.ContractResponse;
import com.engineerbiz.contract.dto.CreateAmendmentRequest;
import com.engineerbiz.contract.dto.CreateContractRequest;
import com.engineerbiz.contract.dto.UpdateContractRequest;
import com.engineerbiz.contract.entity.Contract;
import com.engineerbiz.contract.entity.ContractAmendment;
import com.engineerbiz.contract.enums.AmendmentStatus;
import com.engineerbiz.contract.enums.ContractStatus;
import com.engineerbiz.contract.mapper.ContractMapper;
import com.engineerbiz.contract.repository.ContractAmendmentRepository;
import com.engineerbiz.contract.repository.ContractRepository;
import com.engineerbiz.contract.service.ContractService;
import com.engineerbiz.project.entity.Project;
import com.engineerbiz.project.repository.ProjectRepository;
import com.engineerbiz.quotation.entity.Quotation;
import com.engineerbiz.quotation.repository.QuotationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Year;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ContractServiceImpl implements ContractService {

    private final ContractRepository contractRepository;
    private final ContractAmendmentRepository amendmentRepository;
    private final ProjectRepository projectRepository;
    private final QuotationRepository quotationRepository;
    private final ContractMapper contractMapper;

    @Override
    @Transactional
    public ContractResponse createContract(CreateContractRequest request) {
        Project project = projectRepository.findById(request.projectId())
                .orElseThrow(() -> new ResourceNotFoundException("Project", request.projectId()));

        Quotation quotation = null;
        if (request.quotationId() != null) {
            quotation = quotationRepository.findById(request.quotationId())
                    .orElseThrow(() -> new ResourceNotFoundException("Quotation", request.quotationId()));
        }

        Contract contract = new Contract();
        contract.setProject(project);
        contract.setQuotation(quotation);
        contract.setContractNumber(generateContractNumber());
        contract.setTitle(request.title().trim());
        contract.setContractType(request.contractType());
        contract.setStatus(ContractStatus.DRAFT);
        contract.setSignedDate(request.signedDate());
        contract.setEffectiveDate(request.effectiveDate());
        contract.setCompletionDate(request.completionDate());
        contract.setOriginalValue(request.originalValue());
        contract.setRevisedValue(request.originalValue());
        contract.setCurrency(request.currency() != null ? request.currency() : "USD");
        contract.setTermsAndConditions(request.termsAndConditions());

        BigDecimal retentionRate = request.retentionPercentage() != null ? request.retentionPercentage() : new BigDecimal("5.00");
        contract.setRetentionPercentage(retentionRate);
        contract.setRetentionAmount(calculateRetentionAmount(request.originalValue(), retentionRate));

        contract.setTaxRate(request.taxRate() != null ? request.taxRate() : BigDecimal.ZERO);

        Contract savedContract = contractRepository.save(contract);

        // Reflect aggregated active contract value onto project
        syncProjectContractValue(project, savedContract);

        log.info("Created contract [{}] for project [{}]", savedContract.getContractNumber(), project.getProjectCode());
        return contractMapper.toResponse(savedContract);
    }

    @Override
    @Transactional(readOnly = true)
    public ContractResponse getContractById(UUID id) {
        Contract contract = contractRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Contract", id));
        return contractMapper.toResponse(contract);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ContractResponse> getContractsByProject(UUID projectId) {
        if (!projectRepository.existsById(projectId)) {
            throw new ResourceNotFoundException("Project", projectId);
        }
        return contractRepository.findByProjectIdOrderByCreatedAtDesc(projectId).stream()
                .map(contractMapper::toResponse)
                .toList();
    }

    @Override
    @Transactional
    public ContractResponse updateContract(UUID id, UpdateContractRequest request) {
        Contract contract = contractRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Contract", id));

        contract.setTitle(request.title().trim());
        contract.setContractType(request.contractType());
        contract.setStatus(request.status());
        contract.setSignedDate(request.signedDate());
        contract.setEffectiveDate(request.effectiveDate());
        contract.setCompletionDate(request.completionDate());
        contract.setTermsAndConditions(request.termsAndConditions());

        if (request.originalValue() != null) {
            contract.setOriginalValue(request.originalValue());
            BigDecimal totalAdjustments = contract.getAmendments().stream()
                    .filter(a -> a.getStatus() == AmendmentStatus.CLIENT_APPROVED)
                    .map(ContractAmendment::getAmountAdjustment)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            contract.setRevisedValue(request.originalValue().add(totalAdjustments));

            if (request.retentionPercentage() != null) {
                contract.setRetentionPercentage(request.retentionPercentage());
            }
            contract.setRetentionAmount(calculateRetentionAmount(contract.getRevisedValue(), contract.getRetentionPercentage()));
        }

        if (request.taxRate() != null) {
            contract.setTaxRate(request.taxRate());
        }

        Contract updated = contractRepository.save(contract);
        if (updated.getProject() != null) {
            syncProjectContractValue(updated.getProject(), updated);
        }
        log.info("Updated contract [{}]", updated.getContractNumber());
        return contractMapper.toResponse(updated);
    }

    @Override
    @Transactional
    public ContractAmendmentResponse addAmendment(UUID contractId, CreateAmendmentRequest request) {
        Contract contract = contractRepository.findById(contractId)
                .orElseThrow(() -> new ResourceNotFoundException("Contract", contractId));

        int nextIndex = contract.getAmendments().size() + 1;
        String amendmentNumber = String.format("VO-%s-%02d", contract.getContractNumber(), nextIndex);

        ContractAmendment amendment = new ContractAmendment();
        amendment.setContract(contract);
        amendment.setAmendmentNumber(amendmentNumber);
        amendment.setTitle(request.title().trim());
        amendment.setReason(request.reason());
        amendment.setStatus(AmendmentStatus.PROPOSED);
        amendment.setAmountAdjustment(request.amountAdjustment() != null ? request.amountAdjustment() : BigDecimal.ZERO);
        amendment.setDaysExtension(request.daysExtension() != null ? request.daysExtension() : 0);

        ContractAmendment saved = amendmentRepository.save(amendment);
        log.info("Logged Variation Order [{}] for contract [{}]", saved.getAmendmentNumber(), contract.getContractNumber());
        return contractMapper.toAmendmentResponse(saved);
    }

    @Override
    @Transactional
    public ContractAmendmentResponse approveAmendment(UUID contractId, UUID amendmentId, UUID approvedBy) {
        Contract contract = contractRepository.findById(contractId)
                .orElseThrow(() -> new ResourceNotFoundException("Contract", contractId));

        ContractAmendment amendment = amendmentRepository.findById(amendmentId)
                .orElseThrow(() -> new ResourceNotFoundException("ContractAmendment", amendmentId));

        if (!amendment.getContract().getId().equals(contractId)) {
            throw new BusinessRuleException("Amendment does not belong to specified contract");
        }

        if (amendment.getStatus() == AmendmentStatus.CLIENT_APPROVED) {
            throw new BusinessRuleException("Amendment is already approved");
        }

        if (approvedBy != null
                && approvedBy.equals(amendment.getCreatedBy())
                && !SecurityUtils.isSuperAdmin()) {
            throw new BusinessRuleException("You cannot approve a variation order you created");
        }

        amendment.setStatus(AmendmentStatus.CLIENT_APPROVED);
        amendment.setApprovedDate(LocalDate.now());
        amendment.setApprovedBy(approvedBy);
        ContractAmendment savedAmendment = amendmentRepository.save(amendment);

        // Update contract revised value, retention amount, and timeline (null-safe)
        BigDecimal currentRevised = contract.getRevisedValue() != null ? contract.getRevisedValue() : BigDecimal.ZERO;
        BigDecimal adjustment = amendment.getAmountAdjustment() != null ? amendment.getAmountAdjustment() : BigDecimal.ZERO;
        BigDecimal newRevised = currentRevised.add(adjustment);
        contract.setRevisedValue(newRevised);
        contract.setRetentionAmount(calculateRetentionAmount(newRevised, contract.getRetentionPercentage()));

        if (amendment.getDaysExtension() != null && amendment.getDaysExtension() > 0 && contract.getCompletionDate() != null) {
            contract.setCompletionDate(contract.getCompletionDate().plusDays(amendment.getDaysExtension()));
        }
        contractRepository.save(contract);

        // Reflect aggregated contract value onto project
        Project project = contract.getProject();
        if (project != null) {
            syncProjectContractValue(project, contract);
        }

        log.info("Approved amendment [{}] with adjustment [{}] for contract [{}]",
                amendment.getAmendmentNumber(), amendment.getAmountAdjustment(), contract.getContractNumber());
        return contractMapper.toAmendmentResponse(savedAmendment);
    }

    private BigDecimal calculateRetentionAmount(BigDecimal value, BigDecimal retentionPercentage) {
        if (value == null || retentionPercentage == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return value.multiply(retentionPercentage)
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    private void syncProjectContractValue(Project project, Contract currentContract) {
        List<Contract> projectContracts = contractRepository.findByProjectIdOrderByCreatedAtDesc(project.getId());
        BigDecimal totalValue;
        if (projectContracts == null || projectContracts.isEmpty()) {
            totalValue = currentContract.getRevisedValue() != null
                    ? currentContract.getRevisedValue()
                    : currentContract.getOriginalValue();
        } else {
            boolean includesCurrent = false;
            totalValue = BigDecimal.ZERO;
            for (Contract c : projectContracts) {
                if (c.getId() != null && c.getId().equals(currentContract.getId())) {
                    includesCurrent = true;
                }
                if (c.getStatus() != ContractStatus.TERMINATED && c.getRevisedValue() != null) {
                    totalValue = totalValue.add(c.getRevisedValue());
                }
            }
            if (!includesCurrent && currentContract.getStatus() != ContractStatus.TERMINATED && currentContract.getRevisedValue() != null) {
                totalValue = totalValue.add(currentContract.getRevisedValue());
            }
        }
        project.setContractValue(totalValue != null ? totalValue : BigDecimal.ZERO);
        projectRepository.save(project);
    }

    private synchronized String generateContractNumber() {
        long count = contractRepository.count() + 1;
        int currentYear = Year.now().getValue();
        String code;
        do {
            code = String.format("CTR-%d-%04d", currentYear, count++);
        } while (contractRepository.existsByContractNumber(code));
        return code;
    }
}
