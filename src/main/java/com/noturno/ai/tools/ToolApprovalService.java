package com.noturno.ai.tools;

import com.noturno.model.ChangeProposal;
import com.noturno.service.ChangeProposalService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Decide se uma ferramenta de escrita pode executar direto ou se deve virar uma
 * proposta pendente de aprovacao do usuario ({@code ide.llm.tools.require-approval}).
 */
@Service
public class ToolApprovalService {

    private final ChangeProposalService proposalService;

    @Value("${ide.llm.tools.require-approval:false}")
    private boolean requireApproval = false;

    public ToolApprovalService(ChangeProposalService proposalService) {
        this.proposalService = proposalService;
    }

    public boolean isApprovalRequired(AgentTool tool) {
        return requireApproval && tool != null && tool.requiresApproval();
    }

    public boolean isRequireApproval() {
        return requireApproval;
    }

    public void setRequireApproval(boolean requireApproval) {
        this.requireApproval = requireApproval;
    }

    /** Cria a proposta e avisa a IDE; o arquivo NAO e alterado neste momento. */
    public String propose(String path, String newContent, String source, ToolContext context) {
        ChangeProposal proposal = proposalService.propose(path, newContent, source);
        context.notifyPath("proposal:" + proposal.getProposalId());
        return "ALTERACAO PROPOSTA (aguardando aprovacao do usuario): " + proposal.getProposalId()
                + " em '" + path + "'. O arquivo AINDA NAO foi alterado. "
                + "Informe ao usuario que ele deve revisar e aprovar a alteracao no chat.";
    }

    /** Proposta de operacao estrutural (renomear/excluir/criar pasta); nada e alterado no disco agora. */
    public String proposeOperation(String operation, String path, String newPath, String source, ToolContext context) {
        ChangeProposal proposal = proposalService.proposeOperation(operation, path, newPath, source);
        context.notifyPath("proposal:" + proposal.getProposalId());
        return "OPERACAO PROPOSTA (aguardando aprovacao do usuario): " + proposal.getProposalId()
                + " [" + operation + "] em '" + path + "'. Nada foi alterado ainda. "
                + "Informe ao usuario que ele deve revisar e aprovar a operacao no chat.";
    }
}
