package org.elixir_lang.jps.builder.model;

import junit.framework.TestCase;
import org.jdom.Element;

public class SerializerExtensionTest extends TestCase {
    public void testTheErlangHomeIsLoaded() throws ErlangSdkNameMissing {
        Element additional = new Element("additional");
        additional.setAttribute("erlang-sdk-name", "Erlang 27");
        additional.setAttribute("erlang-sdk-home-path", "/opt/erlang/27");

        SdkProperties properties = new SerializerExtension().getSdkPropertiesSerializers().getFirst().loadProperties(additional);

        assertEquals("Erlang 27", properties.ensureErlangSdkName());
        assertEquals("/opt/erlang/27", properties.getErlangSdkHomePath());
        assertEquals("a copy keeps the home", "/opt/erlang/27", properties.createCopy().getErlangSdkHomePath());
    }
}
