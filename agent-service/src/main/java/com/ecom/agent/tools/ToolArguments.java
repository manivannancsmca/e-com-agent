package com.ecom.agent.tools;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Checks the arguments the model passes to a tool. They are untrusted text: the model may copy something odd
 * from the customer's message, or invent a value. A bad value is never sent to another service; the model gets
 * an INVALID_ARGUMENT result telling it to ask the customer instead (BRD FR-1.7).
 */
final class ToolArguments {

    private static final Pattern ORDER_NUMBER = Pattern.compile("^ORD-[A-Z0-9]{1,16}$");
    private static final Pattern SKU = Pattern.compile("^[A-Z0-9][A-Z0-9-]{1,39}$");
    private static final Pattern CATEGORY = Pattern.compile("^[a-z0-9-]{2,40}$");
    /**
     * Words a model sends as a search word or category when the customer asks about the whole catalog ("how many
     * products do you have?"). No product name or category contains them, so they mean "no filter".
     */
    private static final Set<String> EVERYTHING = Set.of("all", "any", "anything", "everything", "*", "product",
            "products", "item", "items", "catalog", "catalogue", "all products", "all categories");
    private static final Pattern PROPOSAL_ID = Pattern.compile("^PRP-[A-Z0-9]{8}$");

    private ToolArguments() {
    }

    static String orderNumber(String value) {
        String normalized = value == null ? "" : value.strip().toUpperCase(Locale.ROOT);
        if (!ORDER_NUMBER.matcher(normalized).matches()) {
            throw new InvalidArgument("'" + shorten(value) + "' is not an order number. Order numbers look like "
                    + "ORD-1001. Ask the customer for the order number, or use listMyOrders.");
        }
        return normalized;
    }

    static String sku(String value) {
        String normalized = value == null ? "" : value.strip().toUpperCase(Locale.ROOT);
        if (!SKU.matcher(normalized).matches()) {
            throw new InvalidArgument("'" + shorten(value) + "' is not a SKU. SKUs look like SKU-MOU-001: get it "
                    + "from getOrderDetails, or ask the customer which item they mean.");
        }
        return normalized;
    }

    static String reason(String value) {
        String normalized = value == null ? "" : value.strip();
        if (normalized.length() < 3) {
            throw new InvalidArgument("The reason for the refund is missing. Ask the customer why they want a "
                    + "refund before preparing it.");
        }
        if (normalized.length() > 500) {
            throw new InvalidArgument("The reason is too long: summarise it in at most 500 characters.");
        }
        return normalized;
    }

    /** The customer's reason for cancelling an order. */
    static String cancellationReason(String value) {
        String normalized = value == null ? "" : value.strip();
        if (normalized.length() < 3) {
            throw new InvalidArgument("The reason for the cancellation is missing. Ask the customer why they want "
                    + "to cancel the order before preparing it.");
        }
        if (normalized.length() > 300) {
            throw new InvalidArgument("The reason is too long: summarise it in at most 300 characters.");
        }
        return normalized;
    }

    static String proposalId(String value) {
        String normalized = value == null ? "" : value.strip().toUpperCase(Locale.ROOT);
        if (!PROPOSAL_ID.matcher(normalized).matches()) {
            throw new InvalidArgument("'" + shorten(value) + "' is not a proposal id. Proposal ids look like "
                    + "PRP-7K2M9QXA: get it from getMyReplacementProposals.");
        }
        return normalized;
    }

    static int optionNumber(Integer value) {
        if (value == null || value < 1 || value > 9) {
            throw new InvalidArgument("The option number must be the number of one of the proposal's options, "
                    + "e.g. 1 or 2. Ask the customer which option they want.");
        }
        return value;
    }

    /** An optional short text: blank means none, a long one is cut. */
    static String optionalNote(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.strip();
        return normalized.length() <= 300 ? normalized : normalized.substring(0, 300);
    }

    static String query(String value) {
        String normalized = value == null ? "" : value.strip();
        if (normalized.length() < 3 || normalized.length() > 300) {
            throw new InvalidArgument("The search query must be a short question or topic (3 to 300 characters).");
        }
        return normalized;
    }

    /** An optional word from a product name, for a catalog search. "products" or "all" means no filter. */
    static String productQuery(String value) {
        if (value == null || value.isBlank() || EVERYTHING.contains(value.strip().toLowerCase(Locale.ROOT))) {
            return null;
        }
        String normalized = value.strip();
        if (normalized.length() < 2 || normalized.length() > 100) {
            throw new InvalidArgument("The product search must be a word from the product name, e.g. laptop.");
        }
        return normalized;
    }

    /** An optional highest price. Zero or less is a mistake, not "free products". */
    static BigDecimal optionalMaxPrice(BigDecimal value) {
        if (value != null && value.signum() <= 0) {
            throw new InvalidArgument("The highest price must be above 0. Ask the customer for their budget.");
        }
        return value;
    }

    /** An optional lowest price. Zero means "no lowest price"; below zero is a mistake. */
    static BigDecimal optionalMinPrice(BigDecimal value) {
        if (value != null && value.signum() < 0) {
            throw new InvalidArgument("The lowest price must not be below 0. Ask the customer for their budget.");
        }
        return value;
    }

    /** An optional page number, counted from 1 as people do: null means the first page. */
    static int page(Integer value) {
        if (value == null) {
            return 1;
        }
        if (value < 1 || value > 1000) {
            throw new InvalidArgument("The page must be a number from 1, e.g. 2 for the next products.");
        }
        return value;
    }

    /** An optional category: anything that does not look like a category code means "search every category". */
    static String optionalCategory(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.strip().toLowerCase(Locale.ROOT);
        return CATEGORY.matcher(normalized).matches() && !EVERYTHING.contains(normalized) ? normalized : null;
    }

    private static String shorten(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= 40 ? value : value.substring(0, 40) + "...";
    }

    /** Thrown by the checks above; turned into an INVALID_ARGUMENT tool result. */
    static final class InvalidArgument extends RuntimeException {
        InvalidArgument(String message) {
            super(message);
        }
    }
}
