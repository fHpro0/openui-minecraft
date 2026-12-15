package dev.oui.lang;

import java.util.LinkedHashMap;
import java.util.Map;

/** A component instance: a library component with its props mapped by name. */
public final class Element {
    public final String typeName;
    public final Map<String, Object> props;
    /** True while the parser has not received all tokens for this node. */
    public boolean partial;
    /** False when every prop is a static literal, so evaluation can be skipped. */
    public Boolean hasDynamicProps;
    /** The statement this element came from, if it was a statement's own value. */
    public String statementId;
    public String componentId;

    public Element(String typeName, Map<String, Object> props) {
        this.typeName = typeName;
        this.props = props;
    }

    public Element copy() {
        Element e = new Element(typeName, new LinkedHashMap<>(props));
        e.partial = partial;
        e.hasDynamicProps = hasDynamicProps;
        e.statementId = statementId;
        e.componentId = componentId;
        return e;
    }

    public Element withProps(Map<String, Object> newProps) {
        Element e = new Element(typeName, newProps);
        e.partial = partial;
        e.hasDynamicProps = hasDynamicProps;
        e.statementId = statementId;
        e.componentId = componentId;
        return e;
    }

    @Override
    public String toString() {
        return typeName + props;
    }
}
