/*
 * Responsibility: decides whether SQL proposed by the AI may run. First of two independent layers; the second is
 * the database account, which can only read the views in schema "ai" (db/postgres/init/04-ai-views.sh).
 *
 * Everything is refused unless it is listed here. The parser turns the text into a tree, and every object in that
 * tree must be of a known kind, so syntax nobody thought of is refused instead of overlooked. The query that runs is
 * written from the checked tree, never the original text: what was checked is what runs.
 */
package com.smartfactory.ai;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.smartfactory.ai.AiSqlException.Reason;

import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.*;
import net.sf.jsqlparser.expression.operators.arithmetic.*;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.conditional.OrExpression;
import net.sf.jsqlparser.expression.operators.relational.*;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.parser.Node;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.create.table.ColDataType;
import net.sf.jsqlparser.statement.select.*;

import org.springframework.stereotype.Component;

@Component
public class SqlChecker {

    /** Rows shown to the user. One more is fetched, to know whether there were others. */
    public static final int MAX_ROWS = 200;
    static final int MAX_LENGTH = 4000;
    private static final int MAX_NESTING = 15;
    private static final int PARSE_MILLIS = 1000;

    static final Set<String> VIEWS = Set.of("equipment", "status_history", "measurements", "alarms", "lot_runs");

    /** None of these can write, wait, read files or settings, or build very large values. */
    static final Set<String> FUNCTIONS = Set.of(
            "count", "sum", "avg", "min", "max", "stddev", "stddev_samp", "stddev_pop", "variance", "corr",
            "percentile_cont", "percentile_disc", "mode", "bool_and", "bool_or",
            "row_number", "rank", "dense_rank", "percent_rank", "ntile", "lag", "lead", "first_value", "last_value",
            "round", "ceil", "ceiling", "floor", "trunc", "abs", "coalesce", "nullif", "greatest", "least",
            "lower", "upper", "length", "now", "date", "date_trunc", "date_part", "to_char");

    private static final Set<String> TYPES = Set.of(
            "date", "time", "timestamp", "timestamptz", "interval", "numeric", "decimal", "integer", "int", "bigint",
            "smallint", "real", "float", "double precision", "text", "varchar", "boolean",
            "timestamp with time zone", "timestamp without time zone");

    private static final Set<String> FORBIDDEN_WORDS = Set.of(
            "current_user", "session_user", "system_user", "current_role", "current_catalog", "current_schema");

    /** Every kind of object a harmless query consists of. Anything else in the parsed tree is refused. */
    private static final Set<Class<?>> KNOWN = Set.of(
            // structure
            PlainSelect.class, PlainSelect.EmitMode.class, ParenthesedSelect.class, LateralSubSelect.class,
            WithItem.class, SetOperationList.class, SetOperationList.SetOperationType.class, UnionOp.class,
            ExceptOp.class, IntersectOp.class, SelectItem.class, AllColumns.class, AllTableColumns.class, Distinct.class,
            Join.class, ParenthesedFromItem.class, GroupByElement.class, OrderByElement.class,
            OrderByElement.NullOrdering.class, Limit.class, Offset.class, Table.class, Column.class, Alias.class,
            // values
            LongValue.class, DoubleValue.class, StringValue.class, NullValue.class, BooleanValue.class,
            DateTimeLiteralExpression.class, DateTimeLiteralExpression.DateTime.class, IntervalExpression.class,
            TimeKeyExpression.class, SignedExpression.class, CastExpression.class, ColDataType.class,
            // calculations and conditions
            Addition.class, Subtraction.class, Multiplication.class, Division.class, Modulo.class,
            AndExpression.class, OrExpression.class, NotExpression.class, EqualsTo.class, NotEqualsTo.class,
            GreaterThan.class, GreaterThanEquals.class, MinorThan.class, MinorThanEquals.class, Between.class,
            InExpression.class, ExistsExpression.class, IsNullExpression.class, IsBooleanExpression.class,
            IsDistinctExpression.class, LikeExpression.class, LikeExpression.KeyWord.class,
            AnyComparisonExpression.class, AnyType.class, CaseExpression.class, WhenClause.class,
            ExpressionList.class, ParenthesedExpressionList.class, TimezoneExpression.class, ExtractExpression.class,
            // functions and windows
            Function.class, AnalyticExpression.class, AnalyticType.class, OrderByClause.class,
            PartitionByClause.class, DateUnitExpression.class, DateUnitExpression.DateUnit.class, WindowDefinition.class, WindowElement.class, WindowElement.Type.class, WindowOffset.class,
            WindowOffset.Type.class, WindowRange.class);

    /** One piece of SQL text. The order matters: strings and quoted names first. */
    private static final Pattern TOKEN = Pattern.compile("""
            (?<string>'(?:[^']|'')*')|(?<quoted>"[^"]*")|(?<word>[A-Za-z_][A-Za-z0-9_]*)\
            |(?<number>[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)|(?<space>\\s+)|(?<symbol>::|<=|>=|<>|!=|[(),.*+\\-/%=<>])""");

    /** Returns the query to run. Throws {@link AiSqlException} when it is refused. */
    public String check(String sql) {
        if (sql == null || sql.isBlank()) {
            throw invalid("There is no query");
        }
        String text = sql.strip();
        if (text.endsWith(";")) {
            text = text.substring(0, text.length() - 1);
        }
        checkText(text);
        if (!(parse(text) instanceof Select select)) {
            throw refused("Only SELECT is allowed");
        }
        Set<Object> tree = Collections.newSetFromMap(new IdentityHashMap<>());
        collect(select, tree);
        checkTree(tree);
        limitRows(select);
        String result = select.toString();
        checkText(result);
        return result;
    }

    /** Independent of the parser: refuses characters and names that no allowed query needs. */
    private static void checkText(String sql) {
        if (sql.length() > MAX_LENGTH) {
            throw refused("The query is too long");
        }
        Matcher token = TOKEN.matcher(sql);
        int position = 0;
        int depth = 0;
        boolean afterWord = false;      // directly, without a space
        String symbol = "";
        while (position < sql.length()) {
            if (!token.region(position, sql.length()).lookingAt()) {
                throw refused("The query contains a character or operator that is not allowed");
            }
            position = token.end();
            if (token.group("space") != null) {
                afterWord = false;
                symbol = "";
                continue;
            }
            String next = token.group();
            if (token.group("string") != null) {
                if (next.chars().anyMatch(c -> c < ' ' || c > '~' || c == '\\')) {
                    throw refused("Text values may contain only plain English characters");
                }
                if (afterWord) {
                    throw refused("Special text values such as E'...' are not allowed");
                }
            }
            // "1e100000" is a number with 100,000 digits.
            if (token.group("number") != null && (next.length() > 20
                    || position < sql.length() && Character.isLetter(sql.charAt(position)))) {
                throw refused("Only plain numbers are allowed");
            }
            if (symbol.equals("-") && next.equals("-") || symbol.equals("/") && next.equals("*")) {
                throw refused("Comments are not allowed");
            }
            String name = token.group("word") != null ? next.toLowerCase(Locale.ROOT)
                    : token.group("quoted") != null ? unquote(next) : null;
            if (name != null && (name.startsWith("pg_") || FORBIDDEN_WORDS.contains(name)
                    || name.equals("information_schema"))) {
                throw refused("System information is not available");
            }
            if (next.equals("(")) {
                if (++depth > MAX_NESTING) {
                    throw refused("The query is nested too deeply");
                }
            } else if (next.equals(")")) {
                depth--;
            }
            afterWord = token.group("word") != null;
            symbol = token.group("symbol") != null ? next : "";
        }
    }

    private static Statement parse(String sql) {
        try {
            return CCJSqlParserUtil.parse(sql, parser -> parser.withTimeOut(PARSE_MILLIS));
        } catch (JSQLParserException | RuntimeException e) {
            throw invalid("The query is not valid SQL");
        }
    }

    /** Gathers every parser object reachable from {@code value}, whatever field it hides in. */
    private static void collect(Object value, Set<Object> found) {
        if (value instanceof Map<?, ?> map) {
            collect(map.keySet(), found);
            collect(map.values(), found);
            return;
        }
        if (value instanceof Collection<?> items) {
            items.forEach(item -> collect(item, found));
        }
        // Parser nodes only record positions in the text.
        if (value == null || value instanceof Node || !value.getClass().getName().startsWith("net.sf.jsqlparser.")
                || !found.add(value)) {
            return;
        }
        if (!KNOWN.contains(value.getClass())) {
            throw refused("The query uses something that is not allowed: " + value.getClass().getSimpleName());
        }
        if (value.getClass().isEnum()) {
            return;
        }
        for (Class<?> type = value.getClass(); type.getName().startsWith("net.sf."); type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive()) {
                    collect(read(field, value), found);
                }
            }
        }
    }

    private static Object read(Field field, Object owner) {
        try {
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw refused("The query could not be checked");
        }
    }

    private static void checkTree(Set<Object> tree) {
        Set<String> relations = new HashSet<>();
        Set<Object> columnPrefixes = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Object item : tree) {
            if (item instanceof WithItem<?> with) {
                if (with.isRecursive()) {
                    throw refused("Recursive queries are not allowed");
                }
                relations.add(unquote(with.getAlias().getName()));
            } else if (item instanceof Column column && column.getTable() != null) {
                columnPrefixes.add(column.getTable());
            } else if (item instanceof AllTableColumns all) {
                columnPrefixes.add(all.getTable());
            }
        }
        for (Object item : tree) {
            if (item instanceof PlainSelect select && select.getIntoTables() != null) {
                throw refused("SELECT INTO is not allowed");
            } else if (item instanceof Table table) {
                checkTable(table, relations, columnPrefixes.contains(table));
            } else if (item instanceof Function function) {
                checkFunction(function.getName());
            } else if (item instanceof AnalyticExpression function) {
                checkFunction(function.getName());
            } else if (item instanceof ColDataType type
                    && !TYPES.contains(type.getDataType().toLowerCase(Locale.ROOT).strip().replaceAll("\\s*\\(.*", ""))) {
                throw refused("This data type is not allowed");
            }
        }
    }

    private static void checkTable(Table table, Set<String> relations, boolean columnPrefix) {
        String schema = table.getSchemaName();
        boolean inAi = schema != null && unquote(schema).equals("ai");
        String name = unquote(table.getName());
        boolean known = columnPrefix ? schema == null || inAi
                : VIEWS.contains(name) && (schema == null || inAi) || schema == null && relations.contains(name);
        if (!known || table.getNameParts().size() > 2) {
            throw refused("Only these tables are available: " + String.join(", ", VIEWS.stream().sorted().toList()));
        }
    }

    private static void checkFunction(String name) {
        if (!FUNCTIONS.contains(name.toLowerCase(Locale.ROOT))) {
            throw refused("A function in the query is not allowed. Allowed: "
                    + String.join(", ", FUNCTIONS.stream().sorted().toList()));
        }
    }

    private static void limitRows(Select select) {
        Limit limit = select.getLimit();
        // "a UNION b LIMIT 5": the parser may attach the limit to b, although it applies to the whole.
        if (limit == null && select instanceof SetOperationList list
                && list.getSelects().get(list.getSelects().size() - 1) instanceof PlainSelect last) {
            limit = last.getLimit();
            last.setLimit(null);
        }
        long rows = MAX_ROWS + 1L;
        if (limit != null) {
            if (!(limit.getRowCount() instanceof LongValue wanted) || limit.getOffset() != null
                    || limit.getByExpressions() != null) {
                throw refused("LIMIT must be a plain number");
            }
            rows = Math.min(rows, longValue(wanted));
        }
        select.setLimit(new Limit().withRowCount(new LongValue(rows)));
    }

    private static long longValue(LongValue value) {
        try {
            return value.getValue();
        } catch (NumberFormatException e) {
            throw refused("LIMIT must be a plain number");
        }
    }

    private static String unquote(String name) {
        return name.replace("\"", "").toLowerCase(Locale.ROOT);
    }

    private static AiSqlException refused(String message) {
        return new AiSqlException(Reason.NOT_ALLOWED, message);
    }

    private static AiSqlException invalid(String message) {
        return new AiSqlException(Reason.INVALID, message);
    }
}
