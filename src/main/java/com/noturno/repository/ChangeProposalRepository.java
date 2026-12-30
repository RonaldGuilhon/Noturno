package com.noturno.repository;

import com.noturno.model.ChangeProposal;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ChangeProposalRepository extends JpaRepository<ChangeProposal, Long> {

    ChangeProposal findByProposalId(String proposalId);

    List<ChangeProposal> findByStatusOrderByCreatedAtDesc(String status);

    List<ChangeProposal> findByStatusInOrderByCreatedAtDesc(List<String> statuses);

    List<ChangeProposal> findTop50ByOrderByCreatedAtDesc();
}
