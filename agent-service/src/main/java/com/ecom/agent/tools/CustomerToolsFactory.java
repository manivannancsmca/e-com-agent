package com.ecom.agent.tools;

import java.time.Clock;

import org.springframework.stereotype.Component;

import com.ecom.agent.action.PendingActionStore;
import com.ecom.agent.config.AgentProperties;
import com.ecom.agent.downstream.CatalogApi;
import com.ecom.agent.downstream.OrderApi;
import com.ecom.agent.downstream.PolicyApi;
import com.ecom.agent.escalation.EscalationService;
import com.ecom.agent.execution.AgentExecution;
import com.ecom.agent.execution.CustomerContext;
import com.ecom.agent.replacement.ReplacementProposalRepository;

/** Creates the {@link CustomerTools} for one chat message, bound to the customer who sent it. */
@Component
public class CustomerToolsFactory {

    private final OrderApi orders;
    private final PolicyApi policies;
    private final CatalogApi catalog;
    private final PendingActionStore pendingActions;
    private final ReplacementProposalRepository proposals;
    private final EscalationService escalations;
    private final AgentProperties properties;
    private final Clock clock;

    public CustomerToolsFactory(OrderApi orders, PolicyApi policies, CatalogApi catalog,
            PendingActionStore pendingActions, ReplacementProposalRepository proposals,
            EscalationService escalations, AgentProperties properties, Clock clock) {
        this.orders = orders;
        this.policies = policies;
        this.catalog = catalog;
        this.pendingActions = pendingActions;
        this.proposals = proposals;
        this.escalations = escalations;
        this.properties = properties;
        this.clock = clock;
    }

    /** @param customerMessage the message being answered; kept with a case if the customer asks for a human */
    public CustomerTools forCustomer(CustomerContext customer, AgentExecution execution, String customerMessage) {
        return new CustomerTools(customer, execution, customerMessage, orders, policies, catalog, pendingActions,
                proposals, escalations, properties.actions().ttl(), clock);
    }
}
