package chaleira.diff;

import org.fife.ui.rsyntaxtextarea.FileTypeUtil;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rsyntaxtextarea.TokenMaker;
import org.fife.ui.rsyntaxtextarea.TokenMakerFactory;
import org.fife.ui.rsyntaxtextarea.TokenTypes;

import javax.swing.text.Segment;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Cores por linguagem no diff. Usa só o tokenizador da RSyntaxTextArea (que separa palavra-chave,
 * texto, comentário…); quem desenha continua sendo a {@link DiffView}.
 *
 * <p>Num diff, as linhas da versão antiga e da nova vêm misturadas. Para um comentário ou texto de
 * várias linhas continuar colorido, o estado de cada versão é levado à parte: linha removida usa
 * o da antiga, adicionada o da nova, e a de contexto (que está nas duas) atualiza os dois. Um novo
 * trecho (@@) recomeça do zero, porque o que vem antes dele não aparece no diff.
 */
public final class Syntax {

    /** O que a cor representa. A {@link DiffView} escolhe a cor de cada uma. */
    public enum Category { KEYWORD, CONTROL, TYPE, STRING, COMMENT, NUMBER, ANNOTATION, FUNCTION,
        TAG, ATTRIBUTE, VARIABLE, REGEX }

    /** Um trecho colorido de uma linha: [start, end) no texto da linha. */
    public record Span(int start, int end, Category category) {
    }

    private Syntax() {
    }

    /** A linguagem pelo nome (e às vezes pela primeira linha) do arquivo; texto puro se não souber. */
    public static String styleFor(Path file) {
        try {
            String style = FileTypeUtil.get().guessContentType(file.toFile());
            return style != null ? style : SyntaxConstants.SYNTAX_STYLE_NONE;
        } catch (RuntimeException e) {
            return SyntaxConstants.SYNTAX_STYLE_NONE;
        }
    }

    /** Os trechos coloridos de cada linha, na mesma ordem das linhas (lista vazia = sem cor). */
    public static List<List<Span>> highlight(List<DiffLines.Row> rows, String style) {
        List<List<Span>> out = new ArrayList<>(rows.size());
        if (style == null || style.equals(SyntaxConstants.SYNTAX_STYLE_NONE)) {
            for (int i = 0; i < rows.size(); i++) out.add(List.of());
            return out;
        }
        TokenMaker maker = TokenMakerFactory.getDefaultInstance().getTokenMaker(style);
        int oldState = TokenTypes.NULL, newState = TokenTypes.NULL;
        for (DiffLines.Row row : rows) {
            switch (row.kind()) {
                case HUNK, NOTE -> {
                    if (row.kind() == DiffLines.Kind.HUNK) oldState = newState = TokenTypes.NULL;
                    out.add(List.of());
                }
                case REMOVED -> {
                    out.add(spans(maker, row.text(), oldState));
                    oldState = lastState(maker, row.text(), oldState);
                }
                case ADDED -> {
                    out.add(spans(maker, row.text(), newState));
                    newState = lastState(maker, row.text(), newState);
                }
                case CONTEXT -> {
                    out.add(spans(maker, row.text(), newState));
                    newState = lastState(maker, row.text(), newState);
                    oldState = newState;
                }
            }
        }
        return out;
    }

    private static List<Span> spans(TokenMaker maker, String text, int state) {
        List<Span> spans = new ArrayList<>();
        Segment segment = new Segment(text.toCharArray(), 0, text.length());
        for (Token t = maker.getTokenList(segment, state, 0); t != null && t.isPaintable(); t = t.getNextToken()) {
            Category c = category(t.getType());
            if (c == null || t.length() == 0) continue;
            int start = t.getTextOffset();
            spans.add(new Span(start, start + t.length(), c));
        }
        return spans;
    }

    private static int lastState(TokenMaker maker, String text, int state) {
        return maker.getLastTokenTypeOnLine(new Segment(text.toCharArray(), 0, text.length()), state);
    }

    /** Agrupa os tipos de token do tokenizador em poucas cores; null = cor normal do texto. */
    static Category category(int type) {
        return switch (type) {
            case TokenTypes.RESERVED_WORD, TokenTypes.LITERAL_BOOLEAN -> Category.KEYWORD;
            case TokenTypes.RESERVED_WORD_2, TokenTypes.PREPROCESSOR -> Category.CONTROL;
            case TokenTypes.DATA_TYPE -> Category.TYPE;
            case TokenTypes.LITERAL_STRING_DOUBLE_QUOTE, TokenTypes.LITERAL_CHAR, TokenTypes.LITERAL_BACKQUOTE,
                 TokenTypes.MARKUP_TAG_ATTRIBUTE_VALUE, TokenTypes.MARKUP_CDATA,
                 TokenTypes.ERROR_STRING_DOUBLE, TokenTypes.ERROR_CHAR -> Category.STRING;
            case TokenTypes.COMMENT_EOL, TokenTypes.COMMENT_MULTILINE, TokenTypes.COMMENT_DOCUMENTATION,
                 TokenTypes.COMMENT_KEYWORD, TokenTypes.COMMENT_MARKUP, TokenTypes.MARKUP_COMMENT -> Category.COMMENT;
            case TokenTypes.LITERAL_NUMBER_DECIMAL_INT, TokenTypes.LITERAL_NUMBER_FLOAT,
                 TokenTypes.LITERAL_NUMBER_HEXADECIMAL, TokenTypes.ERROR_NUMBER_FORMAT -> Category.NUMBER;
            case TokenTypes.ANNOTATION -> Category.ANNOTATION;
            case TokenTypes.FUNCTION -> Category.FUNCTION;
            case TokenTypes.MARKUP_TAG_NAME, TokenTypes.MARKUP_TAG_DELIMITER, TokenTypes.MARKUP_DTD,
                 TokenTypes.MARKUP_PROCESSING_INSTRUCTION, TokenTypes.MARKUP_CDATA_DELIMITER -> Category.TAG;
            case TokenTypes.MARKUP_TAG_ATTRIBUTE, TokenTypes.MARKUP_ENTITY_REFERENCE -> Category.ATTRIBUTE;
            case TokenTypes.VARIABLE -> Category.VARIABLE;
            case TokenTypes.REGEX -> Category.REGEX;
            default -> null;
        };
    }
}
