/*
 * #%L
 * BSD implementations of Bio-Formats readers and writers
 * %%
 * Copyright (C) 2005 - 2022 Open Microscopy Environment:
 *   - Board of Regents of the University of Wisconsin-Madison
 *   - Glencoe Software, Inc.
 *   - University of Dundee
 * %%
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 * 
 * 1. Redistributions of source code must retain the above copyright notice,
 *    this list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 * 
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDERS OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 * #L%
 */

package loci.formats.in;

import java.io.IOException;
import java.util.ArrayList;
import java.io.File;
import java.io.FileFilter;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Field; 
import java.util.HashMap;
import java.util.TreeMap;
import java.util.List;
import static java.lang.Integer.max;
import java.lang.Math;
import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Locale;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.reader.ReaderException;

import loci.common.Location;
import loci.common.RandomAccessInputStream;
import loci.formats.CoreMetadata;
import loci.formats.FormatException;
import loci.formats.FormatReader;
import loci.formats.FormatTools;
import loci.formats.MetadataTools;
import loci.formats.meta.MetadataStore;
import loci.formats.codec.ZstdCodec;

import ome.units.quantity.Length;
import ome.units.quantity.Time;
import ome.units.UNITS;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Base64;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public class SlideBook7Reader  extends FormatReader {

    public static Logger LOGGER =
        LoggerFactory.getLogger(SlideBook7Reader.class);
    public static final String ENCODING_ASCII = "ascii";
    public static final String ENCODING_BASE64 = "base64";
    public static String Encoding = ENCODING_ASCII ;

    public static Boolean IsAsciiEncoding()
    {
        return SlideBook7Reader.ENCODING_ASCII.equals(SlideBook7Reader.Encoding);
    }

    public static Boolean IsBase64Encoding()
    {
        return SlideBook7Reader.ENCODING_BASE64.equals(SlideBook7Reader.Encoding);
    }

    public static Boolean Exists(String inPath)
    {
        Path path = Paths.get(inPath);
        if (!Files.exists(path) || !Files.isRegularFile(path)) {
            return false;
        }
        return true;
    }

    // type of ROI annotations supported
    enum EGraphicType {
          ePoint,
          eLine,
          eRectangle,
          ePolygon,
          eVolume,
          eObjectPath,    // sequence of submask id's
          eArrow,
          eShape,                 // for stereology marks
          eEllipse
    }

    static class StrIntPair
    {
        public String mStr;
        public Integer mInt;
        public StrIntPair(String theStr, Integer theInt)
        {
            mStr = theStr;
            mInt = theInt;
        }
    }

    static class IntIntPair
    {
        public Integer mInt1;
        public Integer mInt2;
        public IntIntPair(Integer theInt1, Integer theInt2)
        {
            mInt1 = theInt1;
            mInt2 = theInt2;
        }
    }

    class ClassDecoder {

        public void DetectYamlEncoding(String inPath) throws IOException {

            SlideBook7Reader.Encoding = SlideBook7Reader.ENCODING_ASCII;
            if(!SlideBook7Reader.Exists(inPath)) return;

            try (BufferedReader f = new BufferedReader(new FileReader(inPath))) {
                String line;

                while ((line = f.readLine()) != null) {
                    String stripped = line.trim();

                    if (stripped.isEmpty() || stripped.equals("---")) {
                        continue;
                    }

                    if (line.startsWith("Encoding:")) {
                        String value = line.substring("Encoding:".length()).trim().toLowerCase(Locale.ROOT);
                        value = value.replace("\"", "");
                        SlideBook7Reader.LOGGER.debug("DetectYamlEncoding: value is: {}", value);

                        if (value.equals(SlideBook7Reader.ENCODING_BASE64) || value.equals(SlideBook7Reader.ENCODING_ASCII)) {
                            SlideBook7Reader.Encoding = value;
                            return;
                        }

                        throw new IllegalArgumentException("Unknown Encoding value: " + value);
                    }

                    SlideBook7Reader.Encoding = SlideBook7Reader.ENCODING_ASCII;
                    return;
                }
            }
        }

        public String ConvertToString(String inValue,Boolean inReplaceSpecialChars) {
            String val = "";
            if(SlideBook7Reader.IsAsciiEncoding())
            {
                if(inReplaceSpecialChars)
                    val = RestoreSpecialCharacters(inValue);
                else
                    val = inValue;
                return val;
            }
            else if (SlideBook7Reader.IsBase64Encoding())
            {
                SlideBook7Reader.LOGGER.debug("ConvertToString:input  inValue: {}", inValue );
                //val = decodeBase64ToString(inValue);
                val = inValue;
                SlideBook7Reader.LOGGER.debug("ConvertToString: output  val: {}", val );
            }
            return val;
        }


        public Integer ConvertToInteger(String inValue) {
            
            SlideBook7Reader.LOGGER.debug("ConvertToInteger: inValue: {} , Encoding: {}" , inValue , SlideBook7Reader.Encoding);
            if(SlideBook7Reader.IsAsciiEncoding())
            {
                SlideBook7Reader.LOGGER.debug("ConvertToInteger: output  val: {}", Integer.valueOf(inValue) );
                return Integer.valueOf(inValue);
            }
            else if (SlideBook7Reader.IsBase64Encoding())
            {
                Integer val = decodeBase64ToInteger(inValue,true);
                SlideBook7Reader.LOGGER.debug("ConvertToInteger: output  val: {}", val );
                return val;
            }
            else
            {
                throw new IllegalArgumentException("Invalid Encoding: "+SlideBook7Reader.Encoding);
            }
        }

        public Long ConvertToLong(String inValue) {
            if(SlideBook7Reader.IsAsciiEncoding())
            {
                return Long.valueOf(inValue);
            }
            else if (SlideBook7Reader.IsBase64Encoding())
            {
                Long val = decodeBase64ToInt64(inValue);
                return val;
            }
            else
            {
                return 0L;
            }
        }

        public Boolean ConvertToBoolean(String inValue) {
            if(SlideBook7Reader.IsAsciiEncoding())
            {
                if(inValue.equals("true"))
                    return true;
                else
                    return false;
            }
            else if (SlideBook7Reader.IsBase64Encoding())
            {
                long val = decodeBase64ToInteger(inValue,true);
                if(val == 0)
                    return false;
                else
                    return true;
            }
            else
            {
                return false;
            }
        }


        public Double ConvertToDouble(String inValue) {
            if(SlideBook7Reader.IsAsciiEncoding())
            {
                return Double.valueOf(inValue);
            }
            else if (SlideBook7Reader.IsBase64Encoding())
            {
                Double val = decodeBase64ToDouble(inValue);
                return val;
            }
            else
            {
                return 0.0;
            }
        }

        public Float ConvertToFloat(String inValue) {
            if(SlideBook7Reader.IsAsciiEncoding())
            {
                return Float.valueOf(inValue);
            }
            else if (SlideBook7Reader.IsBase64Encoding())
            {
                Float val = decodeBase64ToFloat(inValue);
                return val;
            }
            else
            {
                return 0.0f;
            }
        }




        public byte[] decodeBase64ToBytes(String s) {
            if (s == null) {
                throw new IllegalArgumentException("Input is null");
            }
            return Base64.getDecoder().decode(s.trim());
        }

        public String decodeBase64ToString(String s) {
            byte[] data = decodeBase64ToBytes(s);
            return new String(data, StandardCharsets.UTF_8);
        }

        public int decodeBase64ToInteger(String s, boolean signed) {
            byte[] data = decodeBase64ToBytes(s);

            if (data.length != 1 && data.length != 2 && data.length != 4 && data.length != 8) {
                throw new IllegalArgumentException("Unsupported integer size: " + data.length + " bytes");
            }

            int value = 0;
            for (int i = 0; i < data.length; i++) {
                value |= ((int) (data[i] & 0xFF)) << (8 * i);   // little-endian
            }

            if (signed) {
                int bits = data.length * 8;
                int signBit = 1 << (bits - 1);
                if ((value & signBit) != 0) {
                    value -= (1L << bits);
                }
            }

            return value;
        }

        public long decodeBase64ToLong(String s, boolean signed) {
            byte[] data = decodeBase64ToBytes(s);

            if (data.length != 1 && data.length != 2 && data.length != 4 && data.length != 8) {
                throw new IllegalArgumentException("Unsupported integer size: " + data.length + " bytes");
            }

            long value = 0;
            for (int i = 0; i < data.length; i++) {
                value |= ((long) (data[i] & 0xFF)) << (8 * i);   // little-endian
            }

            if (signed) {
                int bits = data.length * 8;
                long signBit = 1L << (bits - 1);
                if ((value & signBit) != 0) {
                    value -= (1L << bits);
                }
            }

            return value;
        }

        public double decodeBase64ToReal(String s) {
            byte[] data = decodeBase64ToBytes(s);
            ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);

            if (data.length == 4) {
                return bb.getFloat();
            }
            if (data.length == 8) {
                return bb.getDouble();
            }

            throw new IllegalArgumentException("Unsupported floating-point size: " + data.length + " bytes");
        }

        public int decodeBase64ToInt32(String s) {
            byte[] data = decodeBase64ToBytes(s);
            if (data.length != 4) {
                throw new IllegalArgumentException("Expected 4 bytes, got " + data.length);
            }
            return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt();
        }

        public long decodeBase64ToInt64(String s) {
            byte[] data = decodeBase64ToBytes(s);
            if (data.length != 8) {
                throw new IllegalArgumentException("Expected 8 bytes, got " + data.length);
            }
            return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getLong();
        }

        public float decodeBase64ToFloat(String s) {
            byte[] data = decodeBase64ToBytes(s);
            if (data.length != 4) {
                throw new IllegalArgumentException("Expected 4 bytes, got " + data.length);
            }
            return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getFloat();
        }

        public double decodeBase64ToDouble(String s) {
            byte[] data = decodeBase64ToBytes(s);
            if (data.length != 8) {
                throw new IllegalArgumentException("Expected 8 bytes, got " + data.length);
            }
            return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getDouble();
        }

        public int Decode(MappingNode inNode)
        {
            return Decode(inNode,0);
        }

        public int Decode(MappingNode inNode, int inStartIndex)
        {
            Class<? extends ClassDecoder> cls = getClass(); 
            String myName = cls.getName();
            String sbName = GetSBClassName();
            Class<?> theTypeInteger = Integer.class;
            Class<?> theTypeLong = Long.class;
            Class<?> theTypeFloat = Float.class;
            Class<?> theTypeDouble = Double.class;
            Class<?> theTypeBoolean = Boolean.class;
            Class<?> theTypeString = String.class;
            Class<?> theTypeIntegerVector = Integer[].class;
            Class<?> theTypeLongVector = Long[].class;
            Class<?> theTypeFloatVector = Float[].class;
            myName = myName.replaceAll(".*\\$","");

            Field[] fields =  cls.getDeclaredFields();
            HashMap <String,Field> nameToFieldMap = new HashMap<String, Field>();

            for (Field theField:fields) 
            {
                nameToFieldMap.put(theField.getName(),theField);
            }

            List<NodeTuple> theValueClassList = inNode.getValue();
            int theClassIndex;
            for(theClassIndex = inStartIndex; theClassIndex < theValueClassList.size(); theClassIndex++)
            {
                ScalarNode theKeyNode =  (ScalarNode)theValueClassList.get(theClassIndex).getKeyNode();
                String theStr = theKeyNode.getValue();
                SlideBook7Reader.LOGGER.debug("Decode: theStr: {}", theStr);
                if(theStr.equals("EndClass")) break;
                if(!theStr.equals("StartClass")) continue;
                MappingNode theValueMappingNode;
                theValueMappingNode = (MappingNode)theValueClassList.get(theClassIndex).getValueNode();
                List<NodeTuple> theValueAttributeList = theValueMappingNode.getValue();
                for(int theAttrIndex = 0; theAttrIndex < theValueAttributeList.size(); theAttrIndex++)
                {
                    ScalarNode theAttrKeyNode = (ScalarNode)theValueAttributeList.get(theAttrIndex).getKeyNode();
                    Node theAttrValueNode  =  theValueAttributeList.get(theAttrIndex).getValueNode();
                    String theAttrName = theAttrKeyNode.getValue();
                    SlideBook7Reader.LOGGER.debug("Decode: theAttrName: {}", theAttrName);
                    Field theField = nameToFieldMap.get(theAttrName);
                    if(theField == null && theAttrIndex > 0)
                    {
                        DecodeUnknownString(theAttrName,theAttrValueNode);
                        continue;
                    }

                    if(theAttrValueNode  instanceof ScalarNode)
                    {
                        ScalarNode theAttrValueScalarNode = (ScalarNode)theAttrValueNode ;
                        String theAttrValue = theAttrValueScalarNode.getValue();
                        if(theAttrIndex == 0)
                        {
                            if(!theAttrName.equals("ClassName")) break; // error?
                            if(!theAttrValue.equals(sbName)) break;   // not this class
                            continue;
                        }
                        if(theField.getType().isAssignableFrom(theTypeInteger))
                        {
				//avoid crashes when reading unsigned 32 bit numbers
                            try {
                                Integer theVal = ConvertToInteger(theAttrValue);
                                theField.set(this,theVal);
                            } catch (IllegalArgumentException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName() + ": {}", ex.getMessage());
                            } catch (IllegalAccessException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName() + ": {}", ex.getMessage());
                            }
                        }
                        else if(theField.getType().isAssignableFrom(theTypeDouble))
                        {
                            try {
                                Double theVal = ConvertToDouble(theAttrValue);
                                theField.set(this,theVal);
                            } catch (IllegalArgumentException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName()  +": {}", ex.getMessage());
                            } catch (IllegalAccessException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName()  +": {}", ex.getMessage());
                            }
                        }
                        else if(theField.getType().isAssignableFrom(theTypeFloat))
                        {
                            try {
                                Float theVal = ConvertToFloat(theAttrValue);
                                theField.set(this,theVal);
                            } catch (IllegalArgumentException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName()  +": {}", ex.getMessage());
                            } catch (IllegalAccessException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName()  +": {}", ex.getMessage());
                            }
                        }
                        else if(theField.getType().isAssignableFrom(theTypeBoolean))
                        {
                            try {
                                Boolean theVal = ConvertToBoolean(theAttrValue);
                                theField.set(this,theVal);
                            } catch (IllegalArgumentException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName()  +": {}", ex.getMessage());
                            } catch (IllegalAccessException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName()  +": {}", ex.getMessage());
                            }
                        }
                        else if(theField.getType().isAssignableFrom(theTypeString))
                        {
                            String theValue = ConvertToString(theAttrValue,true);
                            try {
                                theField.set(this,theValue);
                            } catch (IllegalArgumentException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName() + ": {}", ex.getMessage());
                            } catch (IllegalAccessException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName() + ": {}", ex.getMessage());
                            }
                        }
                    }
                    else if(theAttrValueNode  instanceof SequenceNode)
                    {
                        SequenceNode theAttrValueSequenceNode = (SequenceNode)theAttrValueNode ;
                        List <Node> theScalarNodeList = theAttrValueSequenceNode.getValue();
                        int theListSize = theScalarNodeList.size();
                        if(theListSize <= 1) continue;

                        if(theField.getType().isAssignableFrom(theTypeIntegerVector))
                        {
                            try {
                                Integer[] theArray = new Integer[theListSize-1];
                                for(int theListNode=0;theListNode<theListSize;theListNode++)
                                {
                                    ScalarNode theAttrValueScalarNode = (ScalarNode)theScalarNodeList.get(theListNode);
                                    String theAttrValue = theAttrValueScalarNode.getValue();
                                    if(theListNode == 0)
                                    {
                                        Integer theSize = ConvertToInteger(theAttrValue);
                                        if(theSize != theListSize-1)
                                        {
                                            SlideBook7Reader.LOGGER.debug("theAttrName: {}", theAttrName);
                                            SlideBook7Reader.LOGGER.debug("theAttrValue: {}", theAttrValue);
                                            SlideBook7Reader.LOGGER.debug("theListSize: {}", theListSize);
                                            SlideBook7Reader.LOGGER.debug("Integer.valueOf(theAttrValue) != theListSize");
                                        }
                                        continue;
                                    }
                                    theArray[theListNode-1] = ConvertToInteger(theAttrValue);
                                }
                                theField.set(this,theArray);
                            } catch (IllegalArgumentException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName() + ": {}", ex.getMessage());
                            } catch (IllegalAccessException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName() + ": {}", ex.getMessage());
                            }

                        }
                        else if(theField.getType().isAssignableFrom(theTypeLongVector))
                        {
                            try {
                                Long[] theArray = new Long[theListSize-1];
                                for(int theListNode=0;theListNode<theListSize;theListNode++)
                                {
                                    ScalarNode theAttrValueScalarNode = (ScalarNode)theScalarNodeList.get(theListNode);
                                    String theAttrValue = theAttrValueScalarNode.getValue();
                                    if(theListNode == 0)
                                    {
                                        Integer theSize = ConvertToInteger(theAttrValue);
                                        if(theSize != theListSize-1)
                                        {
                                            SlideBook7Reader.LOGGER.debug("theAttrName: {}", theAttrName);
                                            SlideBook7Reader.LOGGER.debug("theAttrValue: {}", theAttrValue);
                                            SlideBook7Reader.LOGGER.debug("theListSize: {}", theListSize);
                                            SlideBook7Reader.LOGGER.debug("Long.valueOf(theAttrValue) != theListSize");
                                        }
                                        continue;
                                    }
                                    theArray[theListNode-1] = ConvertToLong(theAttrValue);
                                }
                                theField.set(this,theArray);
                            } catch (IllegalArgumentException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName() + ": {}", ex.getMessage());
                            } catch (IllegalAccessException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName() + ": {}", ex.getMessage());
                            }

                        }
                        else if(theField.getType().isAssignableFrom(theTypeFloatVector))
                        {
                            try {
                                Float[] theArray = new Float[theListSize-1];
                                for(int theListNode=0;theListNode<theListSize;theListNode++)
                                {
                                    ScalarNode theAttrValueScalarNode = (ScalarNode)theScalarNodeList.get(theListNode);
                                    String theAttrValue = theAttrValueScalarNode.getValue();
                                    if(theListNode == 0)
                                    {
                                        Integer theSize = ConvertToInteger(theAttrValue);
                                        if(theSize != theListSize-1)
                                        {
                                            SlideBook7Reader.LOGGER.debug("Integer.valueOf(theAttrValue) != theListSize");
                                        }
                                        continue;
                                    }

                                    theArray[theListNode-1] = ConvertToFloat(theAttrValue);
                                }
                                theField.set(this,theArray);
                            } catch (IllegalArgumentException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName() + ": {}", ex.getMessage());
                            } catch (IllegalAccessException ex) {
                                SlideBook7Reader.LOGGER.warn(ClassDecoder.class.getName() + ": {}", ex.getMessage());
                            }

                        }
                    }
                }
            }
            return theClassIndex +1;
        }

        StrIntPair FindNextClass(MappingNode inNode, int inStartIndex)
        {
            List<NodeTuple> theValueClassList = inNode.getValue();
            int theClassIndex;
            for(theClassIndex = inStartIndex; theClassIndex < theValueClassList.size(); theClassIndex++)
            {
                ScalarNode theKeyNode =  (ScalarNode)theValueClassList.get(theClassIndex).getKeyNode();
                String theStr = theKeyNode.getValue();
                if(theStr.equals("EndClass")) break;
                if(!theStr.equals("StartClass")) continue;
                MappingNode theValueMappingNode;
                        theValueMappingNode = (MappingNode)theValueClassList.get(theClassIndex).getValueNode();
                List<NodeTuple> theValueAttributeList = theValueMappingNode.getValue();
                for(int theAttrIndex = 0; theAttrIndex < theValueAttributeList.size(); theAttrIndex++)
                {
                    ScalarNode theAttrKeyNode = (ScalarNode)theValueAttributeList.get(theAttrIndex).getKeyNode();
                    String theAttrName = theAttrKeyNode.getValue();

                    Node theAttrValueNode  =  theValueAttributeList.get(theAttrIndex).getValueNode();
                    if(theAttrValueNode  instanceof ScalarNode)
                    {
                        ScalarNode theAttrValueScalarNode = (ScalarNode)theAttrValueNode ;
                        String theAttrValue = theAttrValueScalarNode.getValue();
                        if(theAttrIndex == 0)
                        {
                            if(!theAttrName.equals("ClassName")) break; // error?
                            SlideBook7Reader.LOGGER.debug("StrIntPair of: theAttrValue: {}", theAttrValue);
                            return new StrIntPair(theAttrValue,theClassIndex);
                        }
                    }
                }
            }
            return new StrIntPair("",-1);
        }

        public String GetSBClassName()
        {
            Class<? extends ClassDecoder> cls = getClass(); 
            String myName = cls.getName();
            myName = myName.replaceAll(".*\\$","");
            String sbName = myName.replaceAll(".*\\.","");
            return sbName;
        }

        IntIntPair GetIntegerValue(MappingNode inNode, int inStartIndex,String inKeyname)
        {
            SlideBook7Reader.LOGGER.debug("GetIntegerValue: inKeyname: {}", inKeyname);
            StrIntPair theStrIntPair = GetStringValue(inNode,inStartIndex,inKeyname,false);
            SlideBook7Reader.LOGGER.debug("GetIntegerValue: after theStrIntPair.mStr: {}, theStrIntPair.mInt: {} ", theStrIntPair.mStr,  theStrIntPair.mInt);
            if(theStrIntPair.mInt != -1)
            {
                Integer theVal = ConvertToInteger(theStrIntPair.mStr);
                SlideBook7Reader.LOGGER.debug("GetIntegerValue: theVal: {}", theVal);
                return new IntIntPair(theVal,theStrIntPair.mInt);
            }
            return new IntIntPair(-1,-1);
        }

        StrIntPair GetStringValue(MappingNode inNode, int inStartIndex,String inKeyname,Boolean inRestoreSpecialValues)
        {
            ScalarNode theKeyNode;
            ScalarNode theValueNode;
            String theKey;
            String theValue;
            SlideBook7Reader.LOGGER.debug("GetStringValue: inStartIndex: {} , inKeyname: {} ", inStartIndex, inKeyname);
            SlideBook7Reader.LOGGER.debug("GetStringValue: SlideBook7Reader.Encoding: {}", SlideBook7Reader.Encoding);

            List<NodeTuple> theValueClassList = inNode.getValue();
            SlideBook7Reader.LOGGER.debug("GetStringValue: theValueClassList.size(): {}", theValueClassList.size());
            int theNodeIndex;
            for(theNodeIndex = inStartIndex; theNodeIndex < theValueClassList.size(); theNodeIndex++)
            {
                SlideBook7Reader.LOGGER.debug("GetStringValue: theNodeIndex: {}", theNodeIndex);
                theKeyNode =  (ScalarNode)theValueClassList.get(theNodeIndex).getKeyNode();
                theKey = theKeyNode.getValue();
                SlideBook7Reader.LOGGER.debug("GetStringValue: theKey: {}", theKey);
                theValueNode =  (ScalarNode)theValueClassList.get(theNodeIndex).getValueNode();
                theValue = theValueNode.getValue();
                if(theKey.equals(inKeyname))
                {
                    if(inRestoreSpecialValues && SlideBook7Reader.IsAsciiEncoding()) theValue = RestoreSpecialCharacters(theValue);
                    SlideBook7Reader.LOGGER.debug("GetStringValue: theValue: {}", theValue);
                    return new StrIntPair(theValue,theNodeIndex+1);
                }
            }
            return new StrIntPair("",-1);
        }


        protected void DecodeUnknownString(String inUnknownString, Node inAttrValueNode)
        {

        }

        String RestoreSpecialCharacters(String inString)
        {
            String ouString = inString;
            ouString = ouString.replace("_#9;","\t");
            ouString = ouString.replace("_#10;","\n");
            ouString = ouString.replace("_#13;","\r");
            ouString = ouString.replace("_#34;","\"");
            ouString = ouString.replace("_#58;",":");
            ouString = ouString.replace("_#92;","\\");
            ouString = ouString.replace("_#91;","[");
            ouString = ouString.replace("_#93;","]");
            ouString = ouString.replace("_#124;","|");
            ouString = ouString.replace("_#60;","<");
            ouString = ouString.replace("_#62;",">");
            ouString = ouString.replace("_#32;"," ");
            ouString = ouString.replace("__empty","");
            return ouString;
        }

        Integer [] GetIntegerArray(Node inNode,String inLogName, Boolean inFirstIsSize)
        {
            Integer [] theIntegerArray = null;
            String [] theStringArray = null;
            theStringArray = GetStringArray(inNode,inLogName,inFirstIsSize,false);
            if(theStringArray.length <= 0) return theIntegerArray;
            theIntegerArray = new Integer[theStringArray.length];
            for(int theI=0; theI < theStringArray.length; theI++)
            {
                theIntegerArray[theI] = ConvertToInteger(theStringArray[theI]);
            }
            return theIntegerArray;
        }

        Long [] GetLongArray(Node inNode,String inLogName, Boolean inFirstIsSize)
        {
            Long [] theLongArray = null;
            String [] theStringArray = null;
            theStringArray = GetStringArray(inNode,inLogName,inFirstIsSize,false);
            if(theStringArray.length <= 0) return theLongArray;
            theLongArray = new Long[theStringArray.length];
            for(int theI=0; theI < theStringArray.length; theI++)
            {
                theLongArray[theI] = ConvertToLong(theStringArray[theI]);
            }
            return theLongArray;
        }


        Float [] GetFloatArray(Node inNode,String inLogName, Boolean inFirstIsSize)
        {
            Float [] theFloatArray = null;
            String [] theStringArray = null;
            theStringArray = GetStringArray(inNode,inLogName,inFirstIsSize,false);
            if(theStringArray.length <= 0) return theFloatArray;
            theFloatArray = new Float[theStringArray.length];
            for(int theI=0; theI < theStringArray.length; theI++)
            {
                theFloatArray[theI] = ConvertToFloat(theStringArray[theI]);
            }
            return theFloatArray;
        }

        Double [] GetDoubleArray(Node inNode,String inLogName, Boolean inFirstIsSize)
        {
            Double [] theDoubleArray = null;
            String [] theStringArray = null;
            theStringArray = GetStringArray(inNode,inLogName,inFirstIsSize,false);
            if(theStringArray.length <= 0) return theDoubleArray;
            theDoubleArray = new Double[theStringArray.length];
            for(int theI=0; theI < theStringArray.length; theI++)
            {
                theDoubleArray[theI] = ConvertToDouble(theStringArray[theI]);
            }
            return theDoubleArray;
        }


        String [] GetStringArray(Node inNode,String inLogName, Boolean inFirstIsSize,Boolean inRestoreSpecialValues)
        {
            String [] theArray = null;
            if(! (inNode instanceof SequenceNode)) return theArray;//something wrong
            SequenceNode theAttrValueSequenceNode = (SequenceNode)inNode;
            List <Node> theScalarNodeList = theAttrValueSequenceNode.getValue();
            int theListSize = theScalarNodeList.size();
            if(theListSize < 1) return theArray; //something wrong
            Integer theOff = 0;
            if(inFirstIsSize) theOff = 1;
            theArray = new String[theListSize-theOff];
            for(int theListNode=theOff; theListNode < theListSize; theListNode++)
            { 
                ScalarNode theAttrValueScalarNode = (ScalarNode)theScalarNodeList.get(theListNode);
                String theAttrValue = theAttrValueScalarNode.getValue();
                if(theListNode == 0 && inFirstIsSize)
                {
                    Integer theSize = ConvertToInteger(theAttrValue);
                    if(theSize != theListSize)
                    {
                        SlideBook7Reader.LOGGER.debug("GetStringArray: List Size mismatch");
                    }
                    continue;
                }
                theAttrValue = ConvertToString(theAttrValue,inRestoreSpecialValues);
                theArray[theListNode-theOff] = theAttrValue;
            }
            return theArray;
        }


    }

    class CSBFile70 {
        public static final String kSlideSuffix = ".sldy";
        public static final String kZSlideSuffix = ".sldyz";
        public static final String kRootDirSuffix = ".dir";
        public static final String kImageDirSuffix = ".imgdir";
        public static final String kBinaryFileSuffix = ".npy";
        public static final String kZBinaryFileSuffix = ".npyz";
        public static final String kImageRecordFilename = "ImageRecord.yaml";
        public static final String kChannelRecordFilename = "ChannelRecord.yaml";
        public static final String kAnnotationRecordFilename = "AnnotationRecord.yaml";
        public static final String kMaskRecordFilename = "MaskRecord.yaml";
        public static final String kAuxDataFilename = "AuxData.yaml";
        public static final String kElapsedTimesFilename = "ElapsedTimes.yaml";
        public static final String kSAPositionDataFilename = "SAPositionData.yaml";
        public static final String kStagePositionDataFilename = "StagePositionData.yaml";
        public static final int kNumDigitsInTimepoint = 7;

        public String mSlidePath;
        public boolean mIsCompressed;

        public CSBFile70(String inSlidePath)
        {
            mSlidePath = inSlidePath;
            mIsCompressed = false;
            if(mSlidePath.endsWith(kZSlideSuffix)) mIsCompressed = true;
        }

        public String GetSlideRootDirectory()
        {
            String theRootDirectory;
            if(!mIsCompressed) theRootDirectory = mSlidePath.replaceAll(kSlideSuffix +"$",kRootDirSuffix);
            else theRootDirectory= mSlidePath.replaceAll(kZSlideSuffix +"$",kRootDirSuffix);
            //LOGGER.info("theRootDirectory: " + theRootDirectory);
            //SlideBook7Reader.LOGGER.info("SBLogger theRootDirectory: " + theRootDirectory);

            return theRootDirectory;
        }

        public String [] GetListOfImageGroupTitles() 
        {
            String theRootDirectory = GetSlideRootDirectory();
            File[] theDirectories = new File(theRootDirectory).listFiles(new FileFilter() {
                @Override
                public boolean accept(File file) {
                    if(!file.isDirectory()) return false;
                    String theDir = file.getAbsolutePath();
                    if(!theDir.endsWith(kImageDirSuffix)) return false;
                    // check if directroy is empty - no ImageRecord.yaml file or binary files
                    File theImgRecFile = new File(theDir + File.separator + kImageRecordFilename);
                    if(!theImgRecFile.exists()) return false;
                    File [] theFiles = new File(theDir).listFiles(new FileFilter() {
                        @Override
                        public boolean accept(File file) {
                            String thePath = file.getAbsolutePath();
                            //SlideBook7Reader.LOGGER.info("GetListOfImageGroupTitles: file : {}", thePath);
                            if(thePath.endsWith(kBinaryFileSuffix)) return true;
                            if(thePath.endsWith(kZBinaryFileSuffix)) return true;
                            //SlideBook7Reader.LOGGER.info("Not accepted");
                            return false;
                        }
                    });
                    if(theFiles.length == 0) return false;
                    return true;
                }
            });
            if(theDirectories.length == 0)
            {
                SlideBook7Reader.LOGGER.info("GetListOfImageGroupTitles: found no directories");
                String [] none = {};
                return none;
            }
            String []theTitles = new String[theDirectories.length];
            for(int theDir=0;theDir<theDirectories.length;theDir++)
            {
                String thePath = theDirectories[theDir].getAbsolutePath();
                thePath = thePath.replaceAll("\\\\","/");
                thePath = thePath.replaceAll(".*/","");
                thePath = thePath.replaceAll("\\"+kImageDirSuffix,"");

                theTitles[theDir] = thePath;
            }
            return theTitles;
        }

        public String GetImageGroupDirectory(String inTitle)
        {
            if(inTitle == null) return null;

            String theRootDirectory = GetSlideRootDirectory();
            String theImageGroupDirectory = theRootDirectory + File.separator + inTitle + kImageDirSuffix + File.separator;
            return theImageGroupDirectory;
        }

        public String GetImageDataFile(String inTitle, Integer inChannel, Integer inTimepoint )
        {
            if(inTitle == null) return null;
            String theImageGroupDirectory =  GetImageGroupDirectory(inTitle);
            String theSuffix = kBinaryFileSuffix;
            if(mIsCompressed) theSuffix = kZBinaryFileSuffix;
            String thePath = String.format("%s%s%s_Ch%1d_TP%07d%s",theImageGroupDirectory,File.separator,"ImageData",inChannel,inTimepoint,theSuffix);
            return thePath;
        }

        public String GetMaskDataFile(String inTitle, Integer inTimepoint )
        {
            if(inTitle == null) return null;
            String theImageGroupDirectory =  GetImageGroupDirectory(inTitle);
            String thePath = String.format("%s%s%s_TP%07d%s",theImageGroupDirectory,File.separator,"MaskData",inTimepoint,kBinaryFileSuffix);
            return thePath;
        }

        public String GetHistogramDataFile(String inTitle, Integer inChannel, Integer inTimepoint)
        {
            String theImageGroupDirectory =  GetImageGroupDirectory(inTitle);
            String thePath;
            if(inTimepoint >= 0)
                thePath = String.format("%s%s%s_Ch%1d_TP%07d%s",theImageGroupDirectory,File.separator,"HistogramData",inChannel,inTimepoint,kBinaryFileSuffix);
            else // summary
                thePath = String.format("%s%s%s_Ch%1d%s",theImageGroupDirectory,File.separator,"HistogramSummary",inChannel,kBinaryFileSuffix);

            return thePath;
        }
        
        public Integer
        GetChannelIndexOfPath(String inPath)
        {
            int thePos = inPath.lastIndexOf("_Ch");
            SlideBook7Reader.LOGGER.debug("GetChannelIndexOfPath: thePath: {}, thePos: {}" , inPath , thePos);
            if(thePos == -1) return -1;
            String theDigit = inPath.substring(thePos+3,thePos+4);
            SlideBook7Reader.LOGGER.debug("GetChannelIndexOfPath: theDigit: {}", theDigit);
            Integer theChannel = Integer.valueOf(theDigit);
            return theChannel;
        }

        public Integer
        GetTimepointOfPath(String inPath)
        {
            int thePos = inPath.lastIndexOf("_TP");
            if(thePos == -1) return -1;
            String theDigit = inPath.substring(thePos+3,thePos+3+kNumDigitsInTimepoint);
            SlideBook7Reader.LOGGER.debug("GetTimepointOfPath: theDigit: {}", theDigit);
            Integer theTimepoint = Integer.valueOf(theDigit);
            return theTimepoint;
        }

        public String
        RenamePathToTimepoint0(String inPath)
        {
            String ouPath = inPath;
            int thePos = inPath.lastIndexOf("_TP");
            if(thePos == -1) return ouPath;
            ouPath = String.format("%s%s%s",inPath.substring(0,thePos),"_TP0000000",inPath.substring(thePos + 3 + kNumDigitsInTimepoint,inPath.length()));
            return ouPath;
        }

        public String [] GetListOfImageDataFiles(String inTitle)
        {
            return getListOfNpyDataFiles(inTitle,"ImageData");
        }

        public String [] GetListOfMaskDataFiles(String inTitle)
        {
            return getListOfNpyDataFiles(inTitle,"MaskData");
        }

        public String [] GetListOfHistogramDataFiles(String inTitle)
        {
            return getListOfNpyDataFiles(inTitle,"HistogramData");
        }

        public String [] GetListOfHistogramSummaryFiles(String inTitle)
        {
            return getListOfNpyDataFiles(inTitle,"HistogramSummary");
        }

        protected String [] getListOfNpyDataFiles(String inTitle,final String inStartWith)
        {
            String theImageGroupDirectory =  GetImageGroupDirectory(inTitle);

            SlideBook7Reader.LOGGER.debug("getListOfNpyDataFiles: theImageGroupDirectory: {}", theImageGroupDirectory);

            File [] theFiles = new File(theImageGroupDirectory).listFiles(new FileFilter() {
                @Override
                public boolean accept(File file) {
                    String thePath = file.getAbsolutePath();
                    if(!thePath.endsWith(kBinaryFileSuffix) && !thePath.endsWith(kZBinaryFileSuffix)) return false;
                    String theName = file.getName();
                    if(!theName.startsWith(inStartWith)) return false;
                    return true;
                }
            });

            String []theFilePaths = new String[theFiles.length];
            SlideBook7Reader.LOGGER.debug("getListOfNpyDataFiles: theFiles.length: {}", theFiles.length);
            for(int theFil=0;theFil<theFiles.length;theFil++)
            {
                theFilePaths[theFil] = theFiles[theFil].getAbsolutePath();
                SlideBook7Reader.LOGGER.debug("getListOfNpyDataFiles: theIndex: {}, theFilename: {} " , theFil , theFilePaths[theFil]);
            }

            return theFilePaths;
        }
        
    }

    class CNpyHeader {
        Boolean mLittleEndian;
        Boolean mFortranOrder;
        Integer [] mShape;
        Integer mHeaderSize;
        String mDataType ;
        Integer mBytesPerPixel;
        int mCompressionFlag;
        byte mMajorVersion;
        byte mMinorVersion;
        public Boolean ParseNpyHeader(RandomAccessInputStream inStream)
        {
            try {
                inStream.seek(0);
                byte[] theBuffer = new byte[1025]; // header buffer
                theBuffer[0] = theBuffer[1024] = '\0';
                boolean theEOL = false;
                for(mHeaderSize =0;mHeaderSize <1024;mHeaderSize ++)
                {
                    theBuffer[mHeaderSize] = inStream.readByte();
                    if((char)theBuffer[mHeaderSize] == '\n')
                    {
                        theEOL = true;
                        break;
                    }
                }
                mHeaderSize++;

                if(!theEOL)
                {
                    SlideBook7Reader.LOGGER.debug("No carriage return");
                    return false;
                }
                short theHeaderLen;
                mMajorVersion = theBuffer[6];
                mMinorVersion = theBuffer[7];
                mCompressionFlag = mMinorVersion;
                SlideBook7Reader.LOGGER.debug("ParseNpyHeader mCompressionFlag: {}", mCompressionFlag);
                theHeaderLen = ByteArrayToShort(theBuffer,8);
                SlideBook7Reader.LOGGER.debug("Header length: {}", theHeaderLen);
                String theHeader = new String(theBuffer,10,theHeaderLen);
                SlideBook7Reader.LOGGER.debug("Header : {}", theHeader);
                int loc1,loc2;
                loc1 = theHeader.indexOf("descr") + 9;
                String theEndianess = theHeader.substring(loc1,loc1+1);
                mLittleEndian = false;
                if(theEndianess.equals("<")) mLittleEndian = true;
                mDataType = theHeader.substring(loc1+1,loc1+3);
                mBytesPerPixel = 2;
                if(mDataType.equals("u2") || mDataType.equals("i2")) mBytesPerPixel = 2;
                else if(mDataType.equals("u4") || mDataType.equals("i4")) mBytesPerPixel = 4;


                loc1 = theHeader.indexOf("fortran_order") + 16;
                String theFortranOrder = theHeader.substring(loc1,loc1+4);
                mFortranOrder = false;
                if(theFortranOrder.equals("True")) mFortranOrder = true;
                loc1 = theHeader.indexOf("(");
                loc2 = theHeader.indexOf(")");
                String theShape = theHeader.substring(loc1+1,loc2);
                String [] theDims = theShape.split(",",10);
                mShape = new Integer[theDims.length];
                for(int theI=0;theI<theDims.length;theI++)
                {
                    String theTrim = theDims[theI].trim();
                    mShape[theI] = Integer.valueOf(theTrim);
                }
            } catch (IOException ex) {
                return false;
            }
            return true;

        }

        short ByteArrayToShort(byte[] bytes,int offset) {
             int theVal = ((bytes[offset+1] & 0xFF) << 8) | 
                    ((bytes[offset+0] & 0xFF) << 0 );
            return (short)theVal;
        }
        int ByteArrayToInt(byte[] bytes,int offset) {
             return ((bytes[offset+3] & 0xFF) << 24) | 
                    ((bytes[offset+2] & 0xFF) << 16) | 
                    ((bytes[offset+1] & 0xFF) << 8 ) | 
                    ((bytes[offset+0] & 0xFF) << 0 );
        }

    }

    class CSBPoint <T> {
       public T mX; 
       public T mY; 
       public T mZ; 
    }

    class CImageData {
        
    }

    class CImageGroup extends ClassDecoder {

        class CMaskPositions {
            Long [] mCompressedSizes;
            Long [] mFileOffsets;
        }

        class CAnnotations {
            ArrayList <CCubeAnnotation70> mCubeAnnotationList;
            ArrayList <CAnnotation70> mBaseAnnotationList;
            ArrayList <CFRAPRegionAnnotation70> mFRAPRegionAnnotationList;
            ArrayList <CUnknownAnnotation70> mUnknownAnnotationList;
            public CAnnotations() {
                mCubeAnnotationList = new ArrayList <CCubeAnnotation70>();
                mBaseAnnotationList = new ArrayList <CAnnotation70>();
                mFRAPRegionAnnotationList = new ArrayList <CFRAPRegionAnnotation70>();
                mUnknownAnnotationList = new ArrayList <CUnknownAnnotation70>();
            }
        }

        class CAuxFloatData {
            String mXmlDescriptor;
            Float [] mFloatData;
        }

        class CAuxDoubleData {
            String mXmlDescriptor;
            Double [] mDoubleData;
        }

        class CAuxSInt32Data {
            String mXmlDescriptor;
            Integer [] mIntegerData;
        }

        class CAuxSInt64Data {
            String mXmlDescriptor;
            Long [] mLongData;
        }

        class CAuxXmlData {
            String mXmlData;
        }

        ArrayList <CImageData>  mImageDataList; // one per time point
        ArrayList <CMaskPositions>  mMaskPosList; // one per time point
        ArrayList <CAnnotations>  mAnnotationList; // one per time point
        CImageRecord70 mImageRecord;
        ArrayList <CChannelRecord70> mChannelRecordList; // one per channel
        ArrayList <CRemapChannelLUT70> mRemapChannelLUTList; // one per channe;
        ArrayList <CAlignManipRecord70> mAlignManipRecordList; // one per channe;
        ArrayList <CRatioManipRecord70> mRatioManipRecordList; // one per channe;
        ArrayList <CFRETManipRecord70> mFRETManipRecList; // one per channe;
        ArrayList <CRemapManipRecord70> mRemapManipRecList; // one per channe;
        ArrayList <CHistogramRecord70> mHistogramRecordList; // one per channe;
        ArrayList <CMaskRecord70> mMaskRecordList; // mNumMasks
        Integer [] mElapsedTimes;
        ArrayList <Integer []> mSAPositionList; // one value per time point
        ArrayList <CSBPoint <Float>> mStagePositions; // one value per time point
        ArrayList <CAuxFloatData> mAuxFloatDataList;
        ArrayList <CAuxDoubleData> mAuxDoubleDataList;
        ArrayList <CAuxSInt32Data> mAuxSInt32DataList;
        ArrayList <CAuxSInt64Data> mAuxSInt64DataList;
        ArrayList <CAuxXmlData> mAuxXmlDataList;

        CSBFile70 mFile;
        String mImageTitle;
        CNpyHeader mNpyHeader;
        CCompressionBase mCompressor;
        int mLastTimepoint;
        int mLastChannel;
        public Boolean mSingleTimepointFile;
        int mCompressionFlag;

        public CImageGroup(CSBFile70 inFile, String inImageTitle)
        {
            mFile = inFile;
            mImageTitle = inImageTitle;
            mSingleTimepointFile = false;
            mCompressionFlag = 0;
            mLastTimepoint = -1;
            mLastChannel = -1;
        }

        public Boolean Load()
        {
            Boolean theResult = false;

            // load ImageRecord
            SlideBook7Reader.LOGGER.debug("CImageGroup: Load");
            theResult = LoadImageRecord();
            SlideBook7Reader.LOGGER.debug("LoadImageRecord: result: {}", theResult);
            if(!theResult) return false;
            
            theResult = LoadChannelRecord();
            SlideBook7Reader.LOGGER.debug("LoadChannelRecord: result: {}", theResult);
            if(!theResult) return false;
            theResult = LoadMask();
            SlideBook7Reader.LOGGER.debug("LoadMaks: result: {}", theResult);
            if(!theResult) return false;
            theResult = LoadAnnotations();
            SlideBook7Reader.LOGGER.debug("LoadAnnotations: result: {}", theResult);
            if(!theResult) return false;
            theResult = LoadElapsedTimes();
            SlideBook7Reader.LOGGER.debug("LoadElapsedTimes: result: {}", theResult);
            if(!theResult) return false;
            theResult = LoadSAPositions();
            SlideBook7Reader.LOGGER.debug("LoadSAPositions: result: {}", theResult);
            if(!theResult) return false;
            theResult = LoadStagePosition();
            SlideBook7Reader.LOGGER.debug("LoadStagePosition: result: {}", theResult);
            if(!theResult) return false;
            theResult = LoadAuxData();
            SlideBook7Reader.LOGGER.debug("LoadAuxData: result: {}", theResult);
            if(!theResult) return false;

            return true;
        }

        public Boolean LoadImageRecord()
        {
            SlideBook7Reader.Encoding = SlideBook7Reader.ENCODING_ASCII;

            try (InputStream inputStream = new FileInputStream(mFile.GetImageGroupDirectory(mImageTitle) + CSBFile70.kImageRecordFilename); 
                Reader inputStreamReader = new InputStreamReader(inputStream);) {
                Yaml yaml = new Yaml();
                MappingNode theNode = (MappingNode)yaml.compose(inputStreamReader);

                mImageRecord = new CImageRecord70();
                int theLastIndex = mImageRecord.Decode(theNode);
                SlideBook7Reader.LOGGER.debug("LoadImageRecord: theLastIndex: {}", theLastIndex);

                // verify correct number of timepoints/channels in image record
                if(!CountImageDataFiles())
                {
                  SlideBook7Reader.LOGGER.debug("CountImageDataFiles: Did not succeed " );
                  return false;
                }
                SlideBook7Reader.LOGGER.debug("CountImageDataFiles: OK " );

            } catch (IOException e) {

                e.printStackTrace();
            }

            return true;

        }
        public int IsSFMT(String inPath) throws IOException
        {
            // open the file and parse the header
            RandomAccessInputStream theStream;
            theStream = new RandomAccessInputStream(inPath);
            CNpyHeader theNpyHeader = new CNpyHeader();
            boolean theRes = theNpyHeader.ParseNpyHeader( theStream);
            theStream.close();
            if(!theRes) return -1;

            // the number of timepoints is in the number of planes field
            if(theNpyHeader.mShape.length == 3)
            {
                int theNumTimepoints = theNpyHeader.mShape[0];
                if(theNumTimepoints > 1) return theNumTimepoints;
            }
            return -1;
        }

        public Boolean CountImageDataFiles()
        {
            String [] theImageFileNames = mFile.GetListOfImageDataFiles(mImageTitle);
            SlideBook7Reader.LOGGER.debug("CountImageDataFiles: theImageFileNames.length: {}", theImageFileNames.length);
            SlideBook7Reader.LOGGER.debug("CountImageDataFiles: mImageRecord.mNumChannels: {}", mImageRecord.mNumChannels);
            SlideBook7Reader.LOGGER.debug("CountImageDataFiles: mImageRecord.mNumTimepoints: {}", mImageRecord.mNumTimepoints);
            if(theImageFileNames.length == mImageRecord.mNumChannels*mImageRecord.mNumTimepoints) return true; // all in order

            // check for single file containing multi time points
            if(theImageFileNames.length == mImageRecord.mNumChannels && mImageRecord.mNumPlanes == 1)
            {
                int theNumTimepoints = 0;
                for(int theFile=0; theFile < theImageFileNames.length; theFile++)
                {
                    int theShapeTP = -1;
                    try {
                        theShapeTP = IsSFMT(theImageFileNames[theFile]);
                    } catch (IOException e) {

                        e.printStackTrace();
                    }
                    if(theShapeTP < 0) continue;
                    // we are using min in case a channel has less timepoints than another one (crashed between channels)
                    if(theNumTimepoints < theShapeTP)  theNumTimepoints = theShapeTP;
                }
                if(theNumTimepoints == 0) theNumTimepoints = 1;
                if(theNumTimepoints > 1) mSingleTimepointFile = true;
                mImageRecord.mNumTimepoints = theNumTimepoints;
                return true;
            }

            Integer theMaxChannel = 0;
            Integer theMaxTimepoint = 0;
            for(int theFileIndex = 0;  theFileIndex < theImageFileNames.length; theFileIndex++)
            {
                SlideBook7Reader.LOGGER.debug("CountImageDataFiles: theFileIndex: {}, theFilename: {} ", theFileIndex , theImageFileNames[theFileIndex] );
                Integer theChannel = mFile.GetChannelIndexOfPath(theImageFileNames[theFileIndex]);
                Integer theTimepoint = mFile.GetTimepointOfPath(theImageFileNames[theFileIndex]);
                theMaxChannel = max(theMaxChannel,theChannel+1);
                theMaxTimepoint = max(theMaxTimepoint,theTimepoint+1);
            }
            SlideBook7Reader.LOGGER.debug("CountImageDataFiles: theMaxChannel: {}, theMaxTimepoint: {}", theMaxChannel , theMaxTimepoint);
            if(theMaxChannel == 0 || theMaxTimepoint ==0)
            {
                SlideBook7Reader.LOGGER.warn("CountImageDataFiles: theMaxChannel: {}, theMaxTimepoint: {}", theMaxChannel , theMaxTimepoint);
                //error
                return false;
            }
            mImageRecord.mNumTimepoints = theMaxTimepoint;
            mImageRecord.mNumChannels = theMaxChannel ;
            // create the ImageData classes for each timepoint
            mImageDataList = new ArrayList <CImageData>();
            for(int theTimepoint = 0; theTimepoint < mImageRecord.mNumTimepoints; theTimepoint++)
            {
                mImageDataList.add(new CImageData());
            }
            SlideBook7Reader.LOGGER.debug("CountImageDataFiles: mImageDataList.length: {}", mImageDataList.size());
            return true;

        }

        public Boolean LoadChannelRecord() 
        {
            SlideBook7Reader.Encoding = SlideBook7Reader.ENCODING_ASCII;
            String thePath = mFile.GetImageGroupDirectory(mImageTitle) + CSBFile70.kChannelRecordFilename;
            // check Encoding type
            try
            {
                DetectYamlEncoding(thePath);
            }
            catch (Exception e) {
                SlideBook7Reader.LOGGER.debug("LoadChannelRecord: Exception loading error: {}", e.getMessage());
                e.printStackTrace();
                return false;
            }

            try (InputStream inputStream = new FileInputStream(thePath);
                Reader inputStreamReader = new InputStreamReader(inputStream);) {
                // making sure that the yaml code limit is big enough for this file
                File fil = new File(thePath);
                long length = fil.length();
                LoaderOptions loadingConfig = new LoaderOptions();
                loadingConfig.setCodePointLimit((int)length + 10000);
                Yaml yaml = new Yaml(loadingConfig);
                MappingNode theNode = (MappingNode)yaml.compose(inputStreamReader);
                int theLastIndex = 0;
                StrIntPair thePair;

                mChannelRecordList = new ArrayList<CChannelRecord70>();
                mRemapChannelLUTList = new ArrayList<CRemapChannelLUT70>();
                mAlignManipRecordList = new ArrayList<CAlignManipRecord70>();
                mRatioManipRecordList = new ArrayList<CRatioManipRecord70>();
                mFRETManipRecList = new ArrayList<CFRETManipRecord70>();
                mRemapManipRecList = new ArrayList<CRemapManipRecord70>();
                mHistogramRecordList = new ArrayList<CHistogramRecord70>();

                for(int theChannel = 0; theChannel < mImageRecord.mNumChannels; theChannel++)
                {

                    CChannelRecord70 theChannelRecord = new CChannelRecord70();
                    mChannelRecordList.add(theChannelRecord);

                    CRemapChannelLUT70 theRemapChannelLUT = new CRemapChannelLUT70();
                    CAlignManipRecord70 theAlignManipRecord70 =  new CAlignManipRecord70();  
                    CRatioManipRecord70 theRatioManipRecord70 =  new CRatioManipRecord70();
                    CFRETManipRecord70 theFRETManipRec70 =  new CFRETManipRecord70();
                    CRemapManipRecord70 theRemapManipRec70 =  new CRemapManipRecord70();
                    CHistogramRecord70 theHistogramRecord70 =  new CHistogramRecord70();


                    theLastIndex = theChannelRecord.Decode(theNode,theLastIndex);
                    SlideBook7Reader.LOGGER.debug("theLastIndex: {}", theLastIndex);
                    for(;;)
                    {
                        thePair = FindNextClass(theNode,theLastIndex);
                        if(thePair.mInt >= 0)
                        {
                            if(thePair.mStr.equals(theChannelRecord.GetSBClassName()))
                            {
                                theLastIndex = thePair.mInt;
                                break;
                            }
                            else if (thePair.mStr.equals(theRemapChannelLUT.GetSBClassName()))
                            {
                                theLastIndex = theRemapChannelLUT.Decode(theNode,thePair.mInt);
                                mRemapChannelLUTList.add(theRemapChannelLUT);
                            }
                            else if (thePair.mStr.equals(theAlignManipRecord70.GetSBClassName()))
                            {
                                theLastIndex = theAlignManipRecord70.Decode(theNode,thePair.mInt);
                                mAlignManipRecordList.add(theAlignManipRecord70);
                            }
                            else if (thePair.mStr.equals(theRatioManipRecord70.GetSBClassName()))
                            {
                                theLastIndex = theRatioManipRecord70.Decode(theNode,thePair.mInt);
                                mRatioManipRecordList.add(theRatioManipRecord70);
                            }
                            else if (thePair.mStr.equals(theFRETManipRec70.GetSBClassName()))
                            {
                                theLastIndex = theFRETManipRec70.Decode(theNode,thePair.mInt);
                                mFRETManipRecList.add(theFRETManipRec70);
                            }
                            else if (thePair.mStr.equals(theRemapManipRec70.GetSBClassName()))
                            {
                                theLastIndex = theRemapManipRec70.Decode(theNode,thePair.mInt);
                                mRemapManipRecList.add(theRemapManipRec70);
                            }
                            else if (thePair.mStr.equals(theHistogramRecord70.GetSBClassName()))
                            {
                                theLastIndex = theHistogramRecord70.Decode(theNode,thePair.mInt);
                                mHistogramRecordList.add(theHistogramRecord70);
                                // Read the Histograms here
                            }
                        }
                        else break;
                    }
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
            return true;
        }

        public Boolean LoadMask()
        {
            SlideBook7Reader.Encoding = SlideBook7Reader.ENCODING_ASCII;
            String thePath = mFile.GetImageGroupDirectory(mImageTitle) + CSBFile70.kMaskRecordFilename;

            // check Encoding type
            try
            {
                DetectYamlEncoding(thePath);
            }
            catch (Exception e) {
                SlideBook7Reader.LOGGER.debug("LoadMask: Exception loading error: {}", e.getMessage());
                e.printStackTrace();
                return false;
            }

            try (InputStream inputStream = new FileInputStream(thePath);
                Reader inputStreamReader = new InputStreamReader(inputStream);) {
                // making sure that the yaml code limit is big enough for this file
                File fil = new File(thePath);
                long length = fil.length();
                LoaderOptions loadingConfig = new LoaderOptions();
                loadingConfig.setCodePointLimit((int)length + 10000);
                Yaml yaml = new Yaml(loadingConfig);
                MappingNode theNode = (MappingNode)yaml.compose(inputStreamReader);
                int theLastIndex = 0;
                List<NodeTuple> theValueClassList = theNode.getValue();
                ScalarNode theKeyNode;
                ScalarNode theValueNode;
                Node theCurrentNode;
                String theKey;
                String theValue;
                theKeyNode = (ScalarNode)theValueClassList.get(theLastIndex).getKeyNode();

                theKey = theKeyNode.getValue();
                if(theKey.equals("theNumMasks"))
                {
                    theValueNode =  (ScalarNode)theValueClassList.get(theLastIndex).getValueNode();
                    theValue = theValueNode.getValue();
                    Integer theNumMasks = ConvertToInteger(theValue);
                    SlideBook7Reader.LOGGER.debug("LoadMask: theNumMasks: {}", theNumMasks);
                    mMaskRecordList = new ArrayList<CMaskRecord70>();
                    if(theNumMasks > 0)
                    {
                        theLastIndex = 1;
                        for(int theMask=0; theMask < theNumMasks; theMask++)
                        {
                            CMaskRecord70 theMaskRecord = new CMaskRecord70();
                            theLastIndex = theMaskRecord.Decode(theNode,theLastIndex);
                            mMaskRecordList.add(theMaskRecord);
                        }

                    }
                    else return true;
                    mMaskPosList = new ArrayList<CMaskPositions>();
                    // now loop over  the timepoints
                    for(;theLastIndex< theValueClassList.size();)
                    {
                        IntIntPair theIIPair = GetIntegerValue(theNode,theLastIndex,"theTimepointIndex");
                        theLastIndex = theIIPair.mInt2;
                        if(theLastIndex < 0) break;

                        CMaskPositions thePos = new CMaskPositions();

                        theKeyNode =  (ScalarNode)theValueClassList.get(theLastIndex).getKeyNode();
                        theKey = theKeyNode.getValue();
                        if(!theKey.equals("theMaskCompressedSizes")) break ;//something wrong
                        theCurrentNode =  theValueClassList.get(theLastIndex).getValueNode();
                        thePos.mCompressedSizes = GetLongArray(theCurrentNode,"theMaskCompressedSizes",true);
                        theLastIndex++;

                        theKeyNode =  (ScalarNode)theValueClassList.get(theLastIndex).getKeyNode();
                        theKey = theKeyNode.getValue();
                        if(!theKey.equals("theMaskFileOffsets")) break ;//something wrong
                        theCurrentNode =  theValueClassList.get(theLastIndex).getValueNode();
                        thePos.mFileOffsets = GetLongArray(theCurrentNode,"theMaskFileOffsets",true);
                        theLastIndex++;

                        mMaskPosList.add(thePos);

                    }
                }
            } catch (IOException e) {

                e.printStackTrace();
            }
            return true;
        } 

        public Boolean LoadAnnotations()
        {
            SlideBook7Reader.Encoding = SlideBook7Reader.ENCODING_ASCII;
            String thePath = mFile.GetImageGroupDirectory(mImageTitle) + CSBFile70.kAnnotationRecordFilename;

            // so we will not abort when SlideBook outputted .bin files, just a few RC's
            if(!SlideBook7Reader.Exists(thePath)) return true;

            // check Encoding type
            try
            {
                DetectYamlEncoding(thePath);
            }
            catch (Exception e) {
                SlideBook7Reader.LOGGER.debug("LoadAnnotations: Exception loading error: {}", e.getMessage());
                e.printStackTrace();
                return false;
            }

            try (InputStream inputStream = new FileInputStream(thePath); Reader inputStreamReader = new InputStreamReader(inputStream);)
            {
                // making sure that the yaml code limit is big enough for this file
                File fil = new File(thePath);
                long length = fil.length();
                LoaderOptions loadingConfig = new LoaderOptions();
                loadingConfig.setCodePointLimit((int)length + 10000);
                Yaml yaml = new Yaml(loadingConfig);
                MappingNode theNode = (MappingNode)yaml.compose(inputStreamReader);
                int theLastIndex = 0;
                CDataTableHeaderRecord70 theDataTableHeaderRecord70 = new CDataTableHeaderRecord70();
                theLastIndex = theDataTableHeaderRecord70.Decode(theNode);
                mAnnotationList = new ArrayList<CAnnotations>();
                for(;;)
                {
                    IntIntPair theIIPair = GetIntegerValue(theNode,theLastIndex,"theTimepointIndex");
                    theLastIndex = theIIPair.mInt2;
                    if(theLastIndex < 0) break;

                    CAnnotations theAnno = new CAnnotations();

                    theIIPair = GetIntegerValue(theNode,theLastIndex,"theCubeAnnotation70ListSize");
                    SlideBook7Reader.LOGGER.debug("theCubeAnnotation70ListSize: {}", theIIPair.mInt1);
                    Integer theCubeAnnotation70ListSize = theIIPair.mInt1;
                    theLastIndex = theIIPair.mInt2;

                    for(int theAnnotationIndex = 0;theAnnotationIndex < theCubeAnnotation70ListSize;theAnnotationIndex++)
                    {
                        CCubeAnnotation70 theCubeAnnotation70 = new CCubeAnnotation70();
                        theLastIndex = theCubeAnnotation70.Decode(theNode,theLastIndex);
                        theAnno.mCubeAnnotationList.add(theCubeAnnotation70);
                    }

                    theIIPair = GetIntegerValue(theNode,theLastIndex,"theAnnotation70ListSize");
                    Integer theAnnotation70ListSize = theIIPair.mInt1;
                    theLastIndex = theIIPair.mInt2;
                    for(int theAnnotationIndex = 0;theAnnotationIndex < theAnnotation70ListSize;theAnnotationIndex++)
                    {
                        CAnnotation70 theAnnotation70 = new CAnnotation70();
                        theLastIndex = theAnnotation70.Decode(theNode,theLastIndex);
                        theAnno.mBaseAnnotationList.add(theAnnotation70);
                    }

                    theIIPair = GetIntegerValue(theNode,theLastIndex,"theFRAPRegionAnnotation70ListSize");
                    Integer theFRAPRegionAnnotation70ListSize = theIIPair.mInt1;
                    theLastIndex = theIIPair.mInt2;
                    for(int theAnnotationIndex = 0;theAnnotationIndex < theFRAPRegionAnnotation70ListSize;theAnnotationIndex++)
                    {
                        CFRAPRegionAnnotation70 theFRAPRegionAnnotation70 = new CFRAPRegionAnnotation70();
                        theLastIndex = theFRAPRegionAnnotation70.Decode(theNode,theLastIndex);
                        theAnno.mFRAPRegionAnnotationList.add(theFRAPRegionAnnotation70);
                    }

                    theIIPair = GetIntegerValue(theNode,theLastIndex,"theUnknownAnnotation70ListSize");
                    Integer theUnknownAnnotation70ListSize = theIIPair.mInt1;
                    theLastIndex = theIIPair.mInt2;
                    for(int theAnnotationIndex = 0;theAnnotationIndex < theUnknownAnnotation70ListSize;theAnnotationIndex++)
                    {
                        CUnknownAnnotation70 theUnknownAnnotation70 = new CUnknownAnnotation70();
                        theLastIndex = theUnknownAnnotation70.Decode(theNode,theLastIndex);
                        theAnno.mUnknownAnnotationList.add(theUnknownAnnotation70);
                    }
                    mAnnotationList.add(theAnno);

                }

            } catch (FileNotFoundException e) {
                SlideBook7Reader.LOGGER.debug("LoadAnnotations: FileNotFoundException loading error: {}", e.getMessage());
                e.printStackTrace();
                return false;
            } catch (Exception e) {
                SlideBook7Reader.LOGGER.debug("LoadAnnotations: Exception loading error: {}", e.getMessage());
                e.printStackTrace();
                return false;
            }

            return true;
        }

        public Boolean LoadElapsedTimes()
        {
            SlideBook7Reader.Encoding = SlideBook7Reader.ENCODING_ASCII;
            String thePath = mFile.GetImageGroupDirectory(mImageTitle) + CSBFile70.kElapsedTimesFilename;

            // check Encoding type
            try
            {
                DetectYamlEncoding(thePath);
            }
            catch (Exception e) {
                SlideBook7Reader.LOGGER.debug("LoadElapsedTimes: Exception loading error: {}", e.getMessage());
                e.printStackTrace();
                return false;
            }

            try (InputStream inputStream = new FileInputStream(thePath);
                Reader inputStreamReader = new InputStreamReader(inputStream);) {
                // making sure that the yaml code limit is big enough for this file
                File fil = new File(thePath);
                long length = fil.length();
                LoaderOptions loadingConfig = new LoaderOptions();
                loadingConfig.setCodePointLimit((int)length + 10000);
                Yaml yaml = new Yaml(loadingConfig);
                MappingNode theNode = (MappingNode)yaml.compose(inputStreamReader);
                ScalarNode theKeyNode;
                Node theCurrentNode;
                String theKey;
                int theLastIndex = 0;
                List<NodeTuple> theValueClassList = theNode.getValue();

                theKeyNode =  (ScalarNode)theValueClassList.get(theLastIndex).getKeyNode();
                theKey = theKeyNode.getValue();
                if(!theKey.equals("theElapsedTimes")) return false ;//something wrong
                theCurrentNode =  theValueClassList.get(theLastIndex).getValueNode();
                mElapsedTimes = GetIntegerArray(theCurrentNode,"theElapsedTimesVector",true);
            } catch (IOException e) {

                e.printStackTrace();
            }
            return true;
        }

        public Boolean LoadSAPositions()
        {
            SlideBook7Reader.Encoding = SlideBook7Reader.ENCODING_ASCII;
            String thePath = mFile.GetImageGroupDirectory(mImageTitle) + CSBFile70.kSAPositionDataFilename;

            // check Encoding type
            try
            {
                DetectYamlEncoding(thePath);
            }
            catch (Exception e) {
                SlideBook7Reader.LOGGER.debug("LoadSAPositions: Exception loading error: {}", e.getMessage());
                e.printStackTrace();
                return false;
            }

            try (InputStream inputStream = new FileInputStream(thePath);
                Reader inputStreamReader = new InputStreamReader(inputStream);) {
                // making sure that the yaml code limit is big enough for this file
                File fil = new File(thePath);
                long length = fil.length();
                LoaderOptions loadingConfig = new LoaderOptions();
                loadingConfig.setCodePointLimit((int)length + 10000);
                Yaml yaml = new Yaml(loadingConfig);
                MappingNode theNode = (MappingNode)yaml.compose(inputStreamReader);
                ScalarNode theKeyNode;
                Node theCurrentNode;
                String theKey;
                List<NodeTuple> theValueClassList = theNode.getValue();
                int theLastIndex = 0;

                IntIntPair theIIPair = GetIntegerValue(theNode,theLastIndex,"theImageCount");
                Integer theImageCount = theIIPair.mInt1;
                theLastIndex = theIIPair.mInt2;
                if(theLastIndex < 0) return true;
                mSAPositionList = new ArrayList<Integer []>();

                for(int theImageIndex =0; theImageIndex < theImageCount; theImageIndex++)
                {
                    theKeyNode =  (ScalarNode)theValueClassList.get(theLastIndex).getKeyNode();
                    theKey = theKeyNode.getValue();
                    if(!theKey.equals("theSAPositions")) break ;//something wrong
                    theCurrentNode =  theValueClassList.get(theLastIndex).getValueNode();
                    Integer [] theSAPositionsvector = GetIntegerArray(theCurrentNode,"theSAPositions",true);
                    mSAPositionList.add(theSAPositionsvector);
                    theLastIndex++;
                }
            } catch (IOException e) {

                e.printStackTrace();
            }
            return true;
        }

        public Boolean LoadStagePosition()
        {
            SlideBook7Reader.Encoding = SlideBook7Reader.ENCODING_ASCII;
            String thePath = mFile.GetImageGroupDirectory(mImageTitle) + CSBFile70.kStagePositionDataFilename;

            // check Encoding type
            try
            {
                DetectYamlEncoding(thePath);
            }
            catch (Exception e) {
                SlideBook7Reader.LOGGER.debug("LoadStagePosition: Exception loading error: {}", e.getMessage());
                e.printStackTrace();
                return false;
            }


            try (InputStream inputStream = new FileInputStream(thePath);
                Reader inputStreamReader = new InputStreamReader(inputStream);) {
                // making sure that the yaml code limit is big enough for this file
                File fil = new File(thePath);
                long length = fil.length();
                LoaderOptions loadingConfig = new LoaderOptions();
                loadingConfig.setCodePointLimit((int)length + 10000);
                Yaml yaml = new Yaml(loadingConfig);
                MappingNode theNode = (MappingNode)yaml.compose(inputStreamReader);
                ScalarNode theKeyNode;
                Node theCurrentNode;
                String theKey;
                List<NodeTuple> theValueClassList = theNode.getValue();
                int theLastIndex = 0;

                IntIntPair theIIPair = GetIntegerValue(theNode,theLastIndex,"StructArraySize");
                theLastIndex = theIIPair.mInt2;
                if(theLastIndex < 0) return true;
                mStagePositions = new ArrayList<CSBPoint <Float>>();

                theKeyNode =  (ScalarNode)theValueClassList.get(theLastIndex).getKeyNode();
                theKey = theKeyNode.getValue();
                if(!theKey.equals("StructArrayValues")) return false ;//something wrong
                theCurrentNode =  theValueClassList.get(theLastIndex).getValueNode();
                Float[] thePoints = GetFloatArray(theCurrentNode,"theStagePositionData",false);
                for(int theP=0; theP < thePoints.length -2; theP += 3)
                {
                    CSBPoint <Float> thePoint = new CSBPoint<Float>();
                    thePoint.mX = thePoints[theP];
                    thePoint.mY = thePoints[theP+1];
                    thePoint.mZ = thePoints[theP+2];
                    mStagePositions.add(thePoint);
                }

                theLastIndex++;
            } catch (IOException e) {

                e.printStackTrace();
            }
            return true;
        }
        public Boolean LoadAuxData()
        {
            SlideBook7Reader.Encoding = SlideBook7Reader.ENCODING_ASCII;
            String thePath = mFile.GetImageGroupDirectory(mImageTitle) + CSBFile70.kAuxDataFilename;

            // check Encoding type
            try
            {
                DetectYamlEncoding(thePath);
            }
            catch (Exception e) {
                SlideBook7Reader.LOGGER.debug("LoadAuxData: Exception loading error: {}", e.getMessage());
                e.printStackTrace();
                return false;
            }

            try (InputStream inputStream = new FileInputStream(thePath);
                Reader inputStreamReader = new InputStreamReader(inputStream);) {
                // making sure that the yaml code limit is big enough for this file
                File fil = new File(thePath);
                long length = fil.length();
                LoaderOptions loadingConfig = new LoaderOptions();
                loadingConfig.setCodePointLimit((int)length + 10000);
                Yaml yaml = new Yaml(loadingConfig);
                //Yaml yaml = new Yaml();
                MappingNode theNode = (MappingNode)yaml.compose(inputStreamReader);
                ScalarNode theKeyNode;
                Node theCurrentNode;
                String theKey;
                List<NodeTuple> theValueClassList = theNode.getValue();
                int theLastIndex = 0;

                IntIntPair theIIPair = GetIntegerValue(theNode,theLastIndex,"theAuxFloatDataTablesSize");
                Integer theTableCount = theIIPair.mInt1;
                theLastIndex = theIIPair.mInt2;
                if(theLastIndex < 0) return true;

                //FLOAT
                mAuxFloatDataList = new ArrayList<CAuxFloatData>();

                for(int theTableIndex =0; theTableIndex < theTableCount; theTableIndex++)
                {
                    CAuxFloatData theAux = new CAuxFloatData();
                    CDataTableHeaderRecord70 theAuxDataTable70 = new CDataTableHeaderRecord70();
                    theLastIndex = theAuxDataTable70.Decode(theNode,theLastIndex);
                    StrIntPair theSIPair =  GetStringValue(theNode,theLastIndex,"theXMLDescriptor",true);
                    theAux.mXmlDescriptor = theSIPair.mStr;
                    theLastIndex = theSIPair.mInt;

                    theKeyNode =  (ScalarNode)theValueClassList.get(theLastIndex).getKeyNode();
                    theKey = theKeyNode.getValue();
                    if(!theKey.equals("theAuxData")) return false ;//something wrong

                    theCurrentNode =  theValueClassList.get(theLastIndex).getValueNode();
                    theAux.mFloatData = GetFloatArray(theCurrentNode,"theAuxFloatData",true);
                    theLastIndex++;
                    mAuxFloatDataList.add(theAux);
                }

                // DOUBLE

                theIIPair = GetIntegerValue(theNode,theLastIndex,"theAuxDoubleDataTablesSize");
                theTableCount = theIIPair.mInt1;
                theLastIndex = theIIPair.mInt2;
                if(theLastIndex < 0) return true;
                mAuxDoubleDataList = new ArrayList<CAuxDoubleData>();

                for(int theTableIndex =0; theTableIndex < theTableCount; theTableIndex++)
                {
                    CAuxDoubleData theAux = new CAuxDoubleData();
                    CDataTableHeaderRecord70 theAuxDataTable70 = new CDataTableHeaderRecord70();
                    theLastIndex = theAuxDataTable70.Decode(theNode,theLastIndex);
                    StrIntPair theSIPair =  GetStringValue(theNode,theLastIndex,"theXMLDescriptor",true);
                    theAux.mXmlDescriptor = theSIPair.mStr;
                    theLastIndex = theSIPair.mInt;

                    theKeyNode =  (ScalarNode)theValueClassList.get(theLastIndex).getKeyNode();
                    theKey = theKeyNode.getValue();
                    if(!theKey.equals("theAuxData")) return false ;//something wrong

                    theCurrentNode =  theValueClassList.get(theLastIndex).getValueNode();
                    theAux.mDoubleData = GetDoubleArray(theCurrentNode,"theAuxDoubleData",true);
                    theLastIndex++;
                    mAuxDoubleDataList.add(theAux);
                }

                // SINT32

                theIIPair = GetIntegerValue(theNode,theLastIndex,"theAuxSInt32DataTablesSize");
                theTableCount = theIIPair.mInt1;
                theLastIndex = theIIPair.mInt2;
                if(theLastIndex < 0) return true;
                mAuxSInt32DataList = new ArrayList<CAuxSInt32Data>();

                for(int theTableIndex =0; theTableIndex < theTableCount; theTableIndex++)
                {
                    CAuxSInt32Data theAux = new CAuxSInt32Data();
                    CDataTableHeaderRecord70 theAuxDataTable70 = new CDataTableHeaderRecord70();
                    theLastIndex = theAuxDataTable70.Decode(theNode,theLastIndex);
                    StrIntPair theSIPair =  GetStringValue(theNode,theLastIndex,"theXMLDescriptor",true);
                    theAux.mXmlDescriptor = theSIPair.mStr;
                    theLastIndex = theSIPair.mInt;

                    theKeyNode =  (ScalarNode)theValueClassList.get(theLastIndex).getKeyNode();
                    theKey = theKeyNode.getValue();
                    if(!theKey.equals("theAuxData")) return false ;//something wrong

                    theCurrentNode =  theValueClassList.get(theLastIndex).getValueNode();
                    theAux.mIntegerData = GetIntegerArray(theCurrentNode,"theAuxSInt32Data",true);
                    theLastIndex++;
                    mAuxSInt32DataList.add(theAux);
                }

                // SINT64
                theIIPair = GetIntegerValue(theNode,theLastIndex,"theAuxSInt64DataTablesSize");
                theTableCount = theIIPair.mInt1;
                theLastIndex = theIIPair.mInt2;
                if(theLastIndex < 0) return true;
                mAuxSInt64DataList = new ArrayList<CAuxSInt64Data>();

                for(int theTableIndex =0; theTableIndex < theTableCount; theTableIndex++)
                {
                    CAuxSInt64Data theAux = new CAuxSInt64Data();
                    CDataTableHeaderRecord70 theAuxDataTable70 = new CDataTableHeaderRecord70();
                    theLastIndex = theAuxDataTable70.Decode(theNode,theLastIndex);
                    StrIntPair theSIPair =  GetStringValue(theNode,theLastIndex,"theXMLDescriptor",true);
                    theAux.mXmlDescriptor = theSIPair.mStr;
                    theLastIndex = theSIPair.mInt;

                    theKeyNode =  (ScalarNode)theValueClassList.get(theLastIndex).getKeyNode();
                    theKey = theKeyNode.getValue();
                    if(!theKey.equals("theAuxData")) return false ;//something wrong

                    theCurrentNode =  theValueClassList.get(theLastIndex).getValueNode();
                    theAux.mLongData = GetLongArray(theCurrentNode,"theAuxSInt64Data",true);
                    theLastIndex++;
                    mAuxSInt64DataList.add(theAux);
                }

                // XML
                theIIPair = GetIntegerValue(theNode,theLastIndex,"theAuxSerializedDataTablesSize");
                theTableCount = theIIPair.mInt1;
                theLastIndex = theIIPair.mInt2;
                if(theLastIndex < 0) return true;
                mAuxXmlDataList = new ArrayList<CAuxXmlData>();

                for(int theTableIndex =0; theTableIndex < theTableCount; theTableIndex++)
                {
                    CAuxXmlData theAux = new CAuxXmlData();
                    CDataTableHeaderRecord70 theAuxDataTable70 = new CDataTableHeaderRecord70();
                    theLastIndex = theAuxDataTable70.Decode(theNode,theLastIndex);
                    StrIntPair theSIPair =  GetStringValue(theNode,theLastIndex,"theXMLDescriptor",true);
                    theLastIndex = theSIPair.mInt;

                    theIIPair = GetIntegerValue(theNode,theLastIndex,"theXmlAuxDataSize"); // always 1
                    theLastIndex = theIIPair.mInt2;

                    theSIPair = GetStringValue(theNode,theLastIndex,"theXmlAuxData",true);
                    theAux.mXmlData = theSIPair.mStr;
                    theLastIndex = theSIPair.mInt;
                    mAuxXmlDataList.add(theAux);
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        return true;
        }

        public int GetNumChannels()
        {
            return mImageRecord.mNumChannels;
        }

        public int GetNumColumns()
        {
            return mImageRecord.mWidth;
        }

        public int GetNumRows()
        {
            return mImageRecord.mHeight;
        }

        public int GetNumPlanes()
        {
            return mImageRecord.mNumPlanes;
        }

        public int GetNumPositions()
        {
            int theNumStagePositions = mStagePositions.size();
            if(theNumStagePositions <= 1) return 1;
            CSBPoint <Float> thePoint0 = mStagePositions.get(0);
            SlideBook7Reader.LOGGER.debug("GetNumPositions: thePoint0 mX: {}, mY {}", thePoint0.mX, thePoint0.mY);
            int theNumUniquePositions = 1;
            for(int thePosition = 1; thePosition < theNumStagePositions; thePosition++)
            {
                CSBPoint <Float> thePoint1 = mStagePositions.get(thePosition);
                SlideBook7Reader.LOGGER.debug("GetNumPositions: thePoint1 mX: {}, mY {}", thePoint1.mX, thePoint1.mY);
                if(thePoint0.mX.equals(thePoint1.mX) &&
                   thePoint0.mY.equals(thePoint1.mY)) break;

                theNumUniquePositions++;
            }
            SlideBook7Reader.LOGGER.debug("GetNumPositions: theNumUniquePositions={}", theNumUniquePositions);

            return theNumUniquePositions;
        }

        public int GetNumTimepoints()
        {
            return mImageRecord.mNumTimepoints;
        }

        public int GetElapsedTime(int inTimepoint)
        {
            return  mElapsedTimes[inTimepoint];
        }

        public int GetBytesPerPixel()
        {
            return 2;
        }

        public String GetName()
        {
            return mImageRecord.mName;
        }

        public String GetInfo()
        {
            return mImageRecord.mInfo;
        }

        public String GetChannelName(int inChannel)
        {
            return mChannelRecordList.get(inChannel).mChannelDef.mName;
        }

        public String GetLensName()
        {
            return mImageRecord.mLensDef.mName;
        }

        public double GetMagnification()
        {
            return mImageRecord.mLensDef.mActualMagnification * mImageRecord.mOptovarDef.mMagnification ;
        }

        public float GetVoxelSize()
        {
            float theSize = mImageRecord.mLensDef.mMicronPerPixel;
            if(mImageRecord.mOptovarDef.mMagnification > 0)
                theSize /= mImageRecord.mOptovarDef.mMagnification;
            float theXFactor = mChannelRecordList.get(0).mExposureRecord.mXFactor;
            if(theXFactor > 0) theSize *= theXFactor;
            return theSize;
        }
        
        public float GetInterplaneSpacing()
        {
            return Math.abs(mChannelRecordList.get(0).mExposureRecord.mInterplaneSpacing);
        }

        public int GetExposureTime(int inChannel)
        {
            return mChannelRecordList.get(inChannel).mExposureRecord.mExposureTime;
        }

        public float GetXPosition(int inPosition)
        {
            CSBPoint <Float> thePoint = mStagePositions.get(inPosition);
            return thePoint.mX;
        }

        public float GetYPosition(int inPosition)
        {
            CSBPoint <Float> thePoint = mStagePositions.get(inPosition);
            return thePoint.mY;
        }

        public float GetZPosition(int inPosition, int zplane)
        {
            CSBPoint <Float> thePoint = mStagePositions.get(inPosition);
            return thePoint.mZ + GetInterplaneSpacing() * zplane;
        }

        public Boolean GetSingleTimepointFile()
        {
            return mSingleTimepointFile;
        }

    }


    class CAlignManipRecord70 extends ClassDecoder {
        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        public Integer mManipID;
        public Float mXOffset;
        public Float mYOffset;
        public Float mZOffset;
    }

    class CAnnotation70 extends ClassDecoder {
        public Integer mGraphicType70;
        public Integer mDependencyType70;
        public String mText;
        public Boolean[] mChannelMask;
        public Integer mGroupId; // timelapse or position capture group
        public Integer mPlaneId; // image plane
        public Integer mSequenceId; // path id
        public Integer mObjectId; // mask or submask id
        public Integer mDependencyRef; // association with object dependencies
        public Integer mVersion;		// Identifies the version of the structure
        public Integer mByteOrdering;
        public CSBPoint <Double> mFieldOffsetMicrons;
        public Double mFieldMicronsPerPixel;
        public Boolean mFieldOffsetSet;
        public CSBPoint <Double> mStageOffsetMicrons;
        public Boolean mStageOffsetSet;
        public Boolean mZStageIncreaseTowardsSample;
        public Double mAuxZStageMicrons;
        public Boolean mAuxZStageMicronsSet;
        public Boolean mAuxZStageIncreaseTowardsSample;
        public Boolean mZStageDirectionsValid;
        public Boolean mStoreMicronPositions;
        public Double mRelativePower;
        public Integer mBorderFillPixels;
        public ArrayList <CSBPoint<Integer> > mVertexes;

        public CAnnotation70()
        {
            mFieldOffsetMicrons = new CSBPoint<Double>();
            mStageOffsetMicrons = new CSBPoint<Double>();
        }

        @Override
        protected void DecodeUnknownString(String inUnknownString, Node inAttrValueNode)
        {
            SlideBook7Reader.LOGGER.debug("inUnknownString: {}",inUnknownString);
            if(inAttrValueNode  instanceof ScalarNode)
            {
                ScalarNode theAttrValueScalarNode = (ScalarNode)inAttrValueNode ;
                String theAttrValue = theAttrValueScalarNode.getValue();
                if(inUnknownString.equals("mStageOffsetMicrons.mX")) mStageOffsetMicrons.mX = ConvertToDouble(theAttrValue);
                else if(inUnknownString.equals("mStageOffsetMicrons.mY")) mStageOffsetMicrons.mY = ConvertToDouble(theAttrValue);
                else if(inUnknownString.equals("mFieldOffsetMicrons.mX")) mFieldOffsetMicrons.mX = ConvertToDouble(theAttrValue);
                else if(inUnknownString.equals("mFieldOffsetMicrons.mY")) mFieldOffsetMicrons.mY = ConvertToDouble(theAttrValue);
            }
            else if(inAttrValueNode  instanceof SequenceNode)
            {
                Integer [] thePoints = GetIntegerArray(inAttrValueNode,"inUnknownString",false);
                mVertexes = new ArrayList<CSBPoint<Integer>>();
                for(int theP=0; theP < thePoints.length - 2; theP += 3)
                {
                    CSBPoint <Integer> thePoint = new CSBPoint<Integer>();
                    thePoint.mX = thePoints[theP];
                    thePoint.mY = thePoints[theP+1];
                    thePoint.mZ = thePoints[theP+2];
                    mVertexes.add(thePoint);
                }
            }
        }

    }

    class CChannelDef70 extends ClassDecoder {
        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        public String mName;
        public String mCameraName;

        public CFluorDef70 mFluorDef;  

        @Override
        public int Decode(MappingNode inNode, int inStartIndex)
        {
            mFluorDef = new CFluorDef70();
            int theLastIndex = super.Decode(inNode,inStartIndex);
            theLastIndex = mFluorDef.Decode(inNode,theLastIndex);
            return theLastIndex;
        }

    }

    class CChannelRecord70 extends ClassDecoder {
        
        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        public Integer mNumPlanes;	
        public Integer mNumManip;
        public Long mManipPtr;
        public Integer mDataType;
        public Long mDataTablePtr;	
        public Long mHistogramTablePtr;
        public Long mHistogramSummaryPtr;

        public CExposureRecord70 mExposureRecord;
        public CChannelDef70 mChannelDef;

        @Override
        public int Decode(MappingNode inNode, int inStartIndex)
        {
            mExposureRecord = new CExposureRecord70();
            mChannelDef = new CChannelDef70();

            int theLastIndex = super.Decode(inNode,inStartIndex);
            theLastIndex = mExposureRecord.Decode(inNode,theLastIndex);
            theLastIndex = mChannelDef.Decode(inNode,theLastIndex);
            return theLastIndex;
        }

    }

    class CCube extends ClassDecoder {
        public Integer mTopX;
        public Integer mTopY;
        public Integer mTopZ;
        public Integer mBottomX;
        public Integer mBottomY;
        public Integer mBottomZ;
    }

    class CCubeAnnotation70 extends  ClassDecoder {
        public Boolean mIsBackground;
        public Integer mRegionIndex;
        public Boolean mIsFRAP;
        public String mFRAPDevice;
        public Boolean mIsStimulation;
        public Boolean mIsLLS;
        public Boolean mIsNoLabel;
        public String mReservedBuf;
        public Boolean mIsIntSet;
        public Boolean mIsFloatSet;
        public Integer mIntData;
        public Float mFloatData;
        CAnnotation70 mAnn;
        
        @Override
        public int Decode(MappingNode inNode, int inStartIndex)
        {
            mAnn = new CAnnotation70();
            int theLastIndex = super.Decode(inNode,inStartIndex);
            theLastIndex =  mAnn.Decode(inNode,theLastIndex);
            return theLastIndex;
        }
            
    }

    class CDataTableHeaderRecord70 extends ClassDecoder {
        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        public Long mParentRecordPtr;
        public Integer mChannelIndex;
        public Integer mRows;
        public Integer mColumns;
        public Integer mPlanes;

        public Integer mValueType;
        public Integer mTableType;
        public Integer mTimeBasis;
        public Integer mDescriptorVersion; 
        public Integer mDescriptorSize;
        public Long mDescriptorFileOffset;
        public Integer mStartTime;
        public Integer mTimeInterval;
        public Integer mTimePointsWritten;
        public Integer mTimePointsTableSize;
        public Long mNextTableFileOffset;
    }

    class CExposureRecord70 extends ClassDecoder {
        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        public Float mAuxZStartPosition;
        public Integer mExposureTime;
        public Integer mXOffset;
        public Integer mYOffset;
        public Integer mXExtent;
        public Integer mYExtent;
        public Boolean mBinning;
        public Boolean mTimeLapse;
        public Integer mCaptureType;
        public Integer mXFactor;
        public Integer mYFactor;
        public Integer mNumPlanes;
        public Integer mNuTSACSampleSize;	// number of planes per sample in a SA sweep.
        public Boolean mScanning;		// was this taken using a scanning system (e.g., Vivo 2-Photon)?
        public Float mInterplaneSpacing;
        public Float mInitialOffset;
        public Integer mTimeLapseInterval;
        public Integer mCaptureSetId;	// unique capture id
        public Float mXStartPosition;
        public Float mYStartPosition;
        public Float mZStartPosition;
        public Integer mCaptureFlags;
        public Integer mAuxCaptureFlags;
        public Integer mMoveFieldRightSign; // negative if moving stage right decreases stage x values
        public Integer mMoveFieldDownSign;  // negative if moving stage down decreases stage y values
    }

    class CFluorDef70 extends ClassDecoder {
        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        
        public String mName;
        public Integer mLaserPowerPos;
        public Integer mCameraBitDepth;
        public Integer mAuxFilterWheel7Pos;
        public Integer mNumExposuresAverage;
        public Float mExcitationLambda;
        public Integer mAuxFilterWheel5Pos;
        public Integer mAuxFilterWheel6Pos;
        public Float mLambda;
        public Integer mTurretPosition;
        public Boolean mUV;
        public Integer mImagingMode;
        public Integer mExcitationWheelPos;
        public Integer mEmissionWheelPos;
        public Integer mLightSource;
        public Boolean mTransmittedModePrompt;
        public Integer mLambdaOptions;
        public Integer mAuxFilterWheel4Pos;
        public Integer mDefaultColor;
        public Integer mChannelType;
        public Integer mLCDPos;
        public Integer mTIRFPos;
        public Float[] mRGBFactor;
        public Integer mFilterSet;
        public Integer mCamera;
        public Integer mOcularPhotoTurretPos;
        public Integer mCameraVideoTurretPos;
        public Integer mIlluminationMode;
        public Integer mAltSourcePosition;
        public Integer mCameraGain;
        public Integer mCameraSpeed;
        public Integer mCameraIntensification;
        public Integer mCameraPort;
        public Integer mCameraParameter1;
        public Integer mNDPos;
        public Integer mHue;
        public Integer mSaturation;
        public Integer mValue;
        public Integer mAuxFilterWheelPos;
        public Integer mDefaultColorDisplay;
        public Integer mAuxNDPos;
        public Integer mAuxFilterWheel2Pos;
        public Integer mAuxFilterWheel3Pos;
    }

    class CFRAPRegionAnnotation70 extends ClassDecoder {
        
        public String mXML;
        ArrayList <CCubeAnnotation70> mRegions;
        CAnnotation70 mAnn;

        @Override
        public int Decode(MappingNode inNode, int inStartIndex)
        {
            mAnn = new CAnnotation70();
            int theLastIndex = super.Decode(inNode,inStartIndex);
            theLastIndex =  mAnn.Decode(inNode,theLastIndex);

            IntIntPair theIIPair = GetIntegerValue(inNode,theLastIndex,"theNumRegions");
            Integer theNumRegions = theIIPair.mInt1;
            theLastIndex = theIIPair.mInt2;
            mRegions = new ArrayList<CCubeAnnotation70>();
            for(int theRegionIndex = 0; theRegionIndex < theNumRegions; theRegionIndex++)
            {
                CCubeAnnotation70 theCubeAnnotation70 = new CCubeAnnotation70() ;
                theLastIndex = theCubeAnnotation70.Decode(inNode,theLastIndex);
                mRegions.add(theCubeAnnotation70);
            }

            return theLastIndex;
        }
            
    }

    class CFRETManipRecord70 extends ClassDecoder {
        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        public Integer mManipID;
        public Integer mFRETParadigm;
        public Float mFdDd;
        public Float mFaAa;
        public Float mDisplayLow;
        public Float mDisplayHigh;
        public Integer mDisplayNormalization;
        public Float mSignalThreshold;
        public Float mPhaseZero;
        public Float mModZero;
        public Float mDonor1Lifetime;
        public Float mDonor1X;
        public Float mDonor1Y;
        public Float mDonor2Lifetime;
        public Float mTwoLifetimeRatio;
        public Float mMainFrequency;
        public Boolean mPhaseFlatFieldCorrected;
        public Boolean mModulationFlatFieldCorrected;
        public Integer mNumPhases;
        public Integer mDarkValue;
        public Integer mFRETMethod;
        public Float mFRETAddParameter;
    }


    class CHistogramRecord70 extends ClassDecoder {
        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;		// 256 bytes + variable vector of mDataBlockSize bytes (should be less than 64KB)
        public Integer mMin;
        public Integer mMax;
        public Float mMean; // 4-byte float for 'mean' is same as return of CImageSet::ComputeStDev
        public Integer mHistogramType;
        public Integer mNumBins;
        public Integer mDataBlockSize; // number of bytes in the data block that follows this structure
        public Integer mChannelIndex;
        public Integer mImageIndex;
    }




    class CImageRecord70 extends ClassDecoder {

        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        
        public Integer mYear;
        public Integer mMonth;
        public Integer mDay;
        public Integer mHour;
        public Integer mMinute;
        public Integer mSecond;
        public Boolean mImported;
        public Integer mNotesLen;
        public Long mNotesPtr;
        public Integer mWidth;
        public Integer mHeight;
        public Integer mNumPlanes;
        public Integer mNumChannels;
        public Long mChannelPtr;
        public Integer mNumTimepoints;
        public Integer mNumMasks;
        public Long mMaskPtr;
        public Integer mNumViews;
        public Long mViewPtr;
        public Integer mXYInterpolationFactor;
        public Integer mZInterpolationFactor;
        public Integer mImageGroupIndex;
        public Long mAnnotationTablePtr;
        public Long mElapsedTimeTablePtr;
        public Long mSAPositionTablePtr;
        public Long mStagePositionTablePtr;
        public Long mAuxDataTablePtr;
        public Integer mNumAuxDataTables;
        public Long [] mThumbNail;
        public Integer mElapsedTimeOffset;

        public String mName;
        public String mInfo;
        public String mUniqueId;

        CLensDef70 mLensDef;
        CMainViewRecord70 mMainViewRecord;
        COptovarDef70 mOptovarDef;

        @Override
        public int Decode(MappingNode inNode)
        {
            mLensDef = new CLensDef70();
            mMainViewRecord = new CMainViewRecord70();
            mOptovarDef = new COptovarDef70();

            int theLastIndex = super.Decode(inNode,0);
            theLastIndex = mLensDef.Decode(inNode,theLastIndex);
            theLastIndex = mOptovarDef.Decode(inNode,theLastIndex);
            theLastIndex = mMainViewRecord.Decode(inNode,theLastIndex);

            return theLastIndex;
        }
    }

    class CLensDef70 extends ClassDecoder {
        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        public String mName;
        public Float mNA;
        public Float mdf;
        public Float mMicronPerPixel;
        public Integer mDeprecatedMagnification;
        public Integer mMedium;
        public Boolean mUV;
        public Integer mTurretPosition;
        public Integer mParfocalOffset;
        public Boolean mDefault;
        public Integer mParfocalOffset2;
        public Float mParcentricOffsetX;
        public Float mParcentricOffsetY;
        public Integer mBrightfieldPos;
        public Integer mDarkfieldPos;
        public Integer mDICPos;
        public Integer mPhasePos;
        public Integer mTLFieldDiaphramPos;
        public Integer mTLApertureDiaphramPos;
        public Integer mDICPrismPos;
        public Integer mTopLensPos;
        public Integer mPolarizerPos;
        public String mCameraName;
        public Float mCameraPixelSize;
        public Float mCameraMagnificationChange;
        public Float mActualMagnification;
    }

    class CMainViewRecord70 extends ClassDecoder {
        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        public Integer mViewID;
        public Integer mRedChannel;
        public Integer mGreenChannel;
        public Integer mBlueChannel;
        public Integer mBkgndChannel;
        public Integer[] mLow;
        public Integer[] mHigh;
        public Integer mColorDisplay;
        public Float mPseudoFrom;
        public Float mPseudoTo;
        public Integer mThumbPlane;
        public Integer mViewOptions;
        public Float[] mGamma;
        public Integer[] mHue;
        public Integer[] mSaturation;
        public Integer[] mValue;
        public Integer[] mChannelEnabled;
        public Integer[] mBitDepth;
        public Float mBlendFraction;
        public Integer mThumbTimePoint;
    }

    class CMaskRecord70 extends ClassDecoder {
        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        public String mName;
        public Integer mNumManip;
        public Long mManipPtr;
        public Long mMaskDataTablePtr;
        public Integer mPersistentSubmasks;
        public String mCentroidFeature;
        public Integer mCentroidChannel;
    }

    class COptovarDef70 extends ClassDecoder {
        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        public String mName;
        public Float mMagnification;
        public Boolean mDefault;
        public Integer mTurretPosition;
    }

    class CRatioManipRecord70 extends ClassDecoder {
        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        public Integer mManipID;
        public Float mKd;
        public Float mRmin;
        public Float mRmax;
        public Float mBeta;
        public Float mRlow;
        public Float mRhigh;
        public Integer mNumBackground;
        public Integer mDenBackground;
        public Float mExposureFactor;
        public Integer mBackX1;
        public Integer mBackY1;
        public Integer mBackX2;
        public Integer mBackY2;
        public Integer mNumMin;
        public Integer mNumMax;
        public Integer mDenMin;
        public Integer mDenMax;
    }

    class CRemapChannelLUT70 extends ClassDecoder{
        public Double[] mCoefficients;
        public Float[] mValues;
        public Boolean[] mInsideRange;

        public Float mLowDesired;
        public Float mHighDesired;
        public Integer mLowGiven;
        public Integer mHighGiven;
        public Boolean mBuiltTable;
        public Integer mRemapType;
        public String mEquationString; 
        public CRemapPoint[] mPoints;
    }

    class CRemapManipRecord70 extends ClassDecoder {
        public Integer mStructID;
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        public Integer mManipID;
        public Integer mRemapType;
        public Integer mNumCalibPoints;
        public Integer mReserved2;
        public Long mCalibDataPtrLow;
        public Long mCalibDataPtrHigh;
    }

    class CRemapPoint extends ClassDecoder {
        public Float mGivenValue;
        public Float mDesiredValue;
        public Float mSamplingStdDev;
        public CCube mCube;
    }

    class CSlideRecord70 extends ClassDecoder {
        public Integer mStructVersion;
        public Integer mByteOrdering;
        public Integer mStructLen;
        public Integer mNotesLen;                // Length of notes text
        public Integer mNumImages;
        public Long mNotesPtr;                // File offset for notes text
        public Long mImagePtr;                // File offset to an array of ImageRecords
        public Integer mPrefsFileLen;            // File size of inline copy of SlideBookPrefs.dat
        public Integer mPrefsOffset;             // File offset to inline copy of SlideBookPrefs.dat
        public Integer mHardwareFileOffset;      // File offset to inline copy of SlideBookHardwareProperties.dat
        public Integer mHighestCount;            // Image serial number -- KK 10.26.96
        public Integer mUncompactedSpace;        // amount of file that can be compacted
        public Integer mCheckpointNumImages;     // number of CImageRecords written at last checkpoint
        public Long mCheckpointImagePtr;      // file offset to checkpoint array of ImageRecords
        public Integer mCheckpointMaxImages;     // maximum number of CImageRecords at checkpoint file offset
        public Integer mHardwareFileLen;         // File size of inline copy of SlideBookHardwareProperties.dat
        public Integer mCaptureStatus;           // Current capture status
        public Integer mDemoFlag;
        public String mName;                     // Slide names are limited to 127 characters
        public String mProjectFolder;
        public String mSpecialBuildStr;
        //public List<Integer> mFileVersion;       // rc file version of SlideBook
        public Integer [] mFileVersion;       // rc file version of SlideBook

    }

    class CUnknownAnnotation70 extends ClassDecoder {
        CAnnotation70 mAnn;

        @Override
        public int Decode(MappingNode inNode, int inStartIndex)
        {
            mAnn = new CAnnotation70();
            int theLastIndex = super.Decode(inNode,inStartIndex);
            theLastIndex =  mAnn.Decode(inNode,theLastIndex);
            return theLastIndex;
        }
    }

    class CCompressionBase {
        public static final int eCompressionNone = 0;
        public static final int eCompressionZstd = 1;      // facebook
        public static final int eCompressionZlib = 2;      // gzip
        public static final int eCompressionLz4 = 3;       // lz4
        public static final int eCompressionJetRaw = 4;
        public static final int eCompressionRLE = 5;       // Run length Encoded

        public String mErrorMessage;
        public int mAlgorythm = eCompressionNone;
        public long mNumX = 0;
        public long mNumY = 0;
        public long mNumZ = 0;
        public long mNumBlocks = 0;
        public long mBufLenBY = 0;
        public long mDataLenBY = 0;
        public Boolean mDictionaryRead = false;
        public int mBlockDictionarySize = 16;
        public int mUint16Size = 2;
        public int mNumberOfThreads = 0;
        public long mDictionaryPosition = 0;
        public long mDataPosition = 0;
        public byte[] mBlockDictionary;
        public byte[]  mOutputBuffer;

        public void Initialize(long inDictionaryPosition,int inAlgorythm,
            int inNumX,int inNumY,int inNumZ,int inNumberOfThreads) {

            mAlgorythm = inAlgorythm;
            mNumX = inNumX;
            mNumY = inNumY;
            mNumZ = inNumZ;
            mNumBlocks = mNumZ;
            mNumberOfThreads = inNumberOfThreads;
            mDictionaryPosition = inDictionaryPosition;
            mDataPosition = mDictionaryPosition + mNumZ * mBlockDictionarySize;
            mDataLenBY = mNumX * mNumY * mUint16Size;
            mBlockDictionary = new byte[(int)mNumBlocks * mBlockDictionarySize];
            mOutputBuffer = new byte[(int)mDataLenBY];
        }

        public void Initialize(long inDictionaryPosition,int inAlgorythm,
            int inNumX,int inNumY,int inNumZ,int inNumBlocks,int inNumberOfThreads)
        {

            mAlgorythm = inAlgorythm;
            mNumX = inNumX;
            mNumY = inNumY;
            mNumZ = inNumZ;
            mNumBlocks = inNumBlocks;
            mNumberOfThreads = inNumberOfThreads;
            mDictionaryPosition = inDictionaryPosition;
            mDataPosition = mDictionaryPosition + mNumBlocks * mBlockDictionarySize;
            mDataLenBY = mNumX * mNumY * mNumZ * mUint16Size;
            mBlockDictionary = new byte[(int)mNumBlocks * mBlockDictionarySize];
            mOutputBuffer = new byte[(int)mDataLenBY];
        }
    
        public void ReadDictionary(RandomAccessInputStream inStream) throws IOException
        {

            SlideBook7Reader.LOGGER.debug("ReadDictionary mDictionaryPosition: {}", mDictionaryPosition);
            inStream.seek(mDictionaryPosition);
            inStream.read(mBlockDictionary,0,(int)mNumBlocks*mBlockDictionarySize);

            mDictionaryRead = true;
        }

        public long convertToLong(byte[] bytes,int offset)
        {
            long value = 0l;

            // Iterating through for loop
            //for (int i=offset; i < offset+8; i++)
            for (int i=offset+8-1; i >= offset; i--)
            {
                byte b = bytes[i];
                // Shifting previous value 8 bits to right and
                // add it with next value
                value = (value << 8) + (b & 255);
            }

            return value;
        }

        public long GetDataOffsetForBlock(int inBlock)
        {
            if(inBlock == 0)
                return mDataPosition;
            SlideBook7Reader.LOGGER.debug("GetDataOffsetForBlock inBlock: {}", inBlock);
            long thePos = convertToLong(mBlockDictionary,(inBlock-1)*mBlockDictionarySize);
            SlideBook7Reader.LOGGER.debug("GetDataOffsetForBlock thePos: {}", thePos);
            long theLen = convertToLong(mBlockDictionary,(inBlock-1)*mBlockDictionarySize+8);
            SlideBook7Reader.LOGGER.debug("GetDataOffsetForBlock theLen: {}", theLen);

            return thePos + theLen;
        }

        public long GetDataSizeForBlock(int inBlock)
        {
            SlideBook7Reader.LOGGER.debug("GetDataOffsetForBlock inBlock: {}", inBlock);
            long theLen = convertToLong(mBlockDictionary,inBlock*mBlockDictionarySize+8);
            SlideBook7Reader.LOGGER.debug("GetDataOffsetForBlock theLen: {}", theLen);
            return theLen;
        }

        public byte[] DecompressBuffer(byte [] inBuffer)throws FormatException, IOException
        {
            SlideBook7Reader.LOGGER.debug("DecompressBuffer: inBuffer.length: {}", inBuffer.length);
            if(mAlgorythm == eCompressionZstd)
            {

                for(int i=0;i<10;i++)
                    SlideBook7Reader.LOGGER.debug("i: {},  val: {}",i, inBuffer[i]);
                byte [] theDecompressedBuf = new ZstdCodec().decompress(inBuffer);
                SlideBook7Reader.LOGGER.debug("DecompressBuffer: theDecompressedBuf.length: {}", theDecompressedBuf.length);
                return theDecompressedBuf;
            }
            else
            {
                return inBuffer;
            }
        }
        
        public byte [] ReadData(RandomAccessInputStream inStream,int inBlock) throws FormatException, IOException
        {

            if( !mDictionaryRead)
                ReadDictionary(inStream);
            
            long theDataPos = GetDataOffsetForBlock(inBlock);
            SlideBook7Reader.LOGGER.debug("ReadData: theDataPos: {}", theDataPos);
            long theCompressedLengthBY = GetDataSizeForBlock(inBlock);
            SlideBook7Reader.LOGGER.debug("ReadData: theCompressedLengthBY: {}", theCompressedLengthBY);

            inStream.seek(theDataPos);

            inStream.read(mOutputBuffer,0,(int)theCompressedLengthBY);
            byte [] theDecompressInput = new byte[(int)theCompressedLengthBY];
            for(int theI=0;theI<theCompressedLengthBY;theI++)
                theDecompressInput[theI] = mOutputBuffer[theI];

            //decompress
            byte [] theUncompressedBuf = DecompressBuffer(theDecompressInput);


            if(theUncompressedBuf.length != mNumX * mNumY *mUint16Size)
            {
                //throw NameError("Error in decoding")
                SlideBook7Reader.LOGGER.error("ReadData, Uncompress wrong size: {}, should be: {}", theUncompressedBuf.length, mNumX * mNumY *mUint16Size);
            }
            else
                SlideBook7Reader.LOGGER.debug("ReadData, Uncompress size: {}", theUncompressedBuf.length);

            return theUncompressedBuf;
        }
    }

    class DataLoader {
        public String mSlidePath;
        public String mErrorMessage;
        public CSBFile70 mFile;
        public CSlideRecord70 mSlideRecord;
        public ArrayList <CImageGroup> mCImageGroupList;
        HashMap <String,RandomAccessInputStream> mPathToStreamMap;
        TreeMap <Integer,String> mCounterToPathMap;
        public static final int kMaxNumberOpenFiles = 100;
        public int mCurrentFileCounter;

        public DataLoader(String inSlidePath)
        {
            mSlidePath = inSlidePath;
            mFile = new CSBFile70(inSlidePath);
            mCImageGroupList = new ArrayList<CImageGroup> ();
            mPathToStreamMap = new HashMap<String,RandomAccessInputStream>();
            mCounterToPathMap = new TreeMap <Integer,String>();
            mCurrentFileCounter = 0;
            mErrorMessage = "";
        }

        public Boolean LoadMetadata()
        {
            try {
                Boolean theResult = ReadSld();
                SlideBook7Reader.LOGGER.debug("LoadMetadata: ReadSld result: {}", theResult);
                if(!theResult) return false;

                // get list of image directories
                String [] theImageTitles = mFile.GetListOfImageGroupTitles();
                for(int theImageGroupIndex = 0; theImageGroupIndex < theImageTitles.length ; theImageGroupIndex++)
                {
                    CImageGroup theImageGroup = new CImageGroup(mFile,theImageTitles[theImageGroupIndex]);
                    theResult = theImageGroup.Load();
                    SlideBook7Reader.LOGGER.debug("LoadMetadata: theImageGroupIndex: {}, theResult: {} ",theImageGroupIndex, theResult);
                    if(theResult) mCImageGroupList.add(theImageGroup);
                }
                return true;
            } catch (Exception e) {
                SlideBook7Reader.LOGGER.warn("Could not load file: " + mSlidePath, e);
                return false;
            }
        }

        public Boolean ReadSld() throws FileNotFoundException
        {
          try (InputStream inputStream = new FileInputStream(mSlidePath);
              Reader inputStreamReader = new InputStreamReader(inputStream)) {
                mSlideRecord = new CSlideRecord70();
                inputStream.close();
                SlideBook7Reader.LOGGER.debug("ReadSld(): mByteOrdering: {}", mSlideRecord.mByteOrdering);
                return true;
            } catch (final ReaderException e) {
                mErrorMessage += "Could not decode file: " + mSlidePath;
                SlideBook7Reader.LOGGER.error("ReadSld(): " + mErrorMessage, e);
                return false;
            } catch (Exception e) {
                mErrorMessage += "Could not load file: " + mSlidePath;
                SlideBook7Reader.LOGGER.error("ReadSld(): " + mErrorMessage, e);
                return false;
            }
        }

        public Boolean ReadSld(InputStream inInputStream) throws FileNotFoundException
        {
            mSlideRecord = new CSlideRecord70();
            try {
                SlideBook7Reader.LOGGER.debug("ReadSld(stream): mByteOrdering: {}", mSlideRecord.mByteOrdering);
                return true;
            } catch (Exception e) {
                mErrorMessage += "Could not load file: " + mSlidePath;
                SlideBook7Reader.LOGGER.error("ReadSld(): " + mErrorMessage, e);
                return false;
            }
        }
        public int GetNumCaptures()
        {
            return mCImageGroupList.size();
        }
        public CImageGroup GetImageGroup(int inCaptureId)
        {
            return mCImageGroupList.get(inCaptureId);
        }

        public boolean ReadPlane(int inCaptureId, byte[] ouBuf,
            int inPositionIndex, int inTimepointIndex, int inZPlaneIndex, int inChannelIndex) throws IOException
        {
            SlideBook7Reader.LOGGER.debug("ReadPlane: inPositionIndex: {}", inPositionIndex);
            SlideBook7Reader.LOGGER.debug("ReadPlane: inTimepointIndex: {}", inTimepointIndex);
            SlideBook7Reader.LOGGER.debug("ReadPlane: inZPlaneIndex: {}", inZPlaneIndex);
            SlideBook7Reader.LOGGER.debug("ReadPlane: inChannelIndex: {}", inChannelIndex);
            CImageGroup theImageGroup = GetImageGroup(inCaptureId);
            // because the format is XYCZT , the inPositionIndex is always 0, so we must ignore GetNumPositions
            int theSbTimepointIndex = inTimepointIndex;// inPositionIndex + theImageGroup.GetNumPositions() * inTimepointIndex;
            String thePath = theImageGroup.mFile.GetImageDataFile(theImageGroup.mImageTitle,inChannelIndex,theSbTimepointIndex);
            int theNumRows = theImageGroup.GetNumRows();
            int theNumColumns = theImageGroup.GetNumColumns();
            int theNumPlanes = theImageGroup.GetNumPlanes();


            if(theNumPlanes == 1) // check if this is a single file for multiple timepoints
            {
                if(theSbTimepointIndex > 0)
                {
                    String theT0Path = theImageGroup.mFile.RenamePathToTimepoint0(thePath);
                    if(theImageGroup.GetSingleTimepointFile())
                    {
                        thePath = theT0Path;
                    }
                }
            }

            RandomAccessInputStream theStream;
            theStream = mPathToStreamMap.get(thePath);
            if(theStream == null)
            {
                if(mCounterToPathMap.size() > kMaxNumberOpenFiles)
                {
                    Integer theKeyValue = mCounterToPathMap.firstKey();
                    String theKeyPath = mCounterToPathMap.get(theKeyValue);
                    if(theKeyPath != null)
                    {
                        RandomAccessInputStream theKeyStream = mPathToStreamMap.get(theKeyPath);
                        if(theKeyStream != null)
                        {
                            theKeyStream.close();
                            mCounterToPathMap.remove(theKeyValue);
                            mPathToStreamMap.remove(theKeyPath);
                        }
                    }
                }
                theStream = new RandomAccessInputStream(thePath);
                mPathToStreamMap.put(thePath,theStream);
                mCounterToPathMap.put(mCurrentFileCounter,thePath);
                mCurrentFileCounter++;
            }
            if(theImageGroup.mNpyHeader == null || inTimepointIndex != theImageGroup.mLastTimepoint || inChannelIndex != theImageGroup.mLastChannel )
            {
                SlideBook7Reader.LOGGER.debug("Resettin npy header, compressor for path "+thePath);
                theImageGroup.mLastTimepoint = inTimepointIndex;
                theImageGroup.mLastChannel = inChannelIndex;

                theImageGroup.mNpyHeader = new CNpyHeader();
                boolean theRes = theImageGroup.mNpyHeader.ParseNpyHeader( theStream);
                if(!theRes) return false;
                theImageGroup.mCompressionFlag = theImageGroup.mNpyHeader.mCompressionFlag;
                SlideBook7Reader.LOGGER.debug("theImageGroup.mCompressionFlag "+theImageGroup.mCompressionFlag);
                if(theImageGroup.mCompressionFlag > 0)
                {
                    theImageGroup.mCompressor = new CCompressionBase();
                    theImageGroup.mCompressor.Initialize(theImageGroup.mNpyHeader.mHeaderSize,theImageGroup.mCompressionFlag,theNumColumns,theNumRows,theNumPlanes,0);
                    theImageGroup.mCompressor.ReadDictionary(theStream);
                }
            }
            long thePlaneSize = theImageGroup.GetNumColumns() * theImageGroup.GetNumRows() * theImageGroup.mNpyHeader.mBytesPerPixel;
            if(theImageGroup.mCompressionFlag == CCompressionBase.eCompressionNone)
            {
                SlideBook7Reader.LOGGER.debug("ReadPlane: thePlaneSize: {}", thePlaneSize);
                long theSeekOffset = theImageGroup.mNpyHeader.mHeaderSize + thePlaneSize * inZPlaneIndex;
                if(theNumPlanes == 1) // check if this is a single file for multiple timepoints
                {
                    if(theImageGroup.GetSingleTimepointFile())
                        theSeekOffset = theImageGroup.mNpyHeader.mHeaderSize + thePlaneSize * inTimepointIndex;
                }
                SlideBook7Reader.LOGGER.debug("ReadPlane: theSeekOffset: {}", theSeekOffset);
                theStream.seek(theSeekOffset);
                theStream.read(ouBuf,0,(int)thePlaneSize);
            }
            else
            {
                try {
                    byte [] theOutBuffer = theImageGroup.mCompressor.ReadData(theStream,inZPlaneIndex);

                    SlideBook7Reader.LOGGER.debug("ReadPlane: theOutBuffer size: {}", theOutBuffer.length);
                    SlideBook7Reader.LOGGER.debug("ReadPlane: ouBuf size: {}", ouBuf.length);
                    for(int theI=0; theI < thePlaneSize ; theI++)
                    {
                        ouBuf[theI] = theOutBuffer[theI];
                    }
                } catch (FormatException e) {
                    SlideBook7Reader.LOGGER.error("ReadPlane(): " +  "Could not read compressed data", e);
                    throw new IOException("Could not read compressed data", e);
                }

            }

            int theMax = 0;
            int theMin = 66000;
            for(int theI=0; theI < thePlaneSize ; theI += 2)
            {
                short theVal = ByteArrayToShort(ouBuf,theI);
                
                if(theVal > theMax) theMax = theVal;
                if(theVal < theMin) theMin = theVal;
            }
            SlideBook7Reader.LOGGER.debug("ReadPlane: theMax: {}", theMax);
            SlideBook7Reader.LOGGER.debug("ReadPlane: theMin: {}", theMin);

            /*
            // byte swap
            for(int theI=0; theI < thePlaneSize ; theI += 2)
            {
                byte t = ouBuf[theI];
                ouBuf[theI] = ouBuf[theI+1];
                ouBuf[theI+1] = t;
            }
            */
            return true;
        }
        short ByteArrayToShort(byte[] bytes,int offset) {
             int theVal = ((bytes[offset+1] & 0xFF) << 8) | 
                    ((bytes[offset+0] & 0xFF) << 0 );
            return (short)theVal;
        }

        public void CloseFile() throws IOException
        {
          for (String key : mPathToStreamMap.keySet()) {
            RandomAccessInputStream stream = mPathToStreamMap.get(key);
            stream.close();
          }
        }

        public String GetRootDirectory()
        {
            String theRootDirectory = mFile.GetSlideRootDirectory();
            SlideBook7Reader.LOGGER.debug("theRootDirectory: {}",theRootDirectory);
            return theRootDirectory;
        }
    }

    DataLoader mDataLoader;

	// -- Constructor --

	public SlideBook7Reader() {
		super("SlideBook 7 SLD (native)", new String[] {"sldy","sldyz"});
		domains = new String[] {FormatTools.LM_DOMAIN};
		suffixSufficient = false;
        SlideBook7Reader.LOGGER.debug(" LOGGER.debug SlideBook7Reader: Constructed\n");
	}

	// -- IFormatReader API methods --

	/* @see loci.formats.IFormatReader#isThisType(RandomAccessInputStream) */
	public boolean isThisType(RandomAccessInputStream stream) throws IOException {
        try {
            if(mDataLoader == null) return false;
            Boolean res = mDataLoader.ReadSld(stream);
            mDataLoader.CloseFile();
            return res;
        } catch (FileNotFoundException e) {

            e.printStackTrace();
        }
        SlideBook7Reader.LOGGER.debug("SlideBook7Reader: isThisType - stream: returning false");

		return false;
	}

	/* @see loci.formats.IFormatReader#isThisType(String, boolean) */
	public boolean isThisType(String file, boolean open) {
        try {
            String mytestfile = file;
            SlideBook7Reader.LOGGER.debug("SlideBook7Reader: isThisType - String - open: {}", open);
            if(open)
            {
                boolean suffixMatch = file.endsWith(".sldy") || file.endsWith(".sldyz");  
                SlideBook7Reader.LOGGER.debug("SlideBook7Reader: isThisType - String: suffixMatch {}", suffixMatch );
                if(!suffixMatch)
                {
                    SlideBook7Reader.LOGGER.debug("SlideBook7Reader: isThisType - String: suffix mismath, returning false");
                    return false;
                }
            }
            // Check the first few bytes to determine if the file can be read by this reader.
            if (!open) return super.isThisType(mytestfile, open); // no file system access

            Location theFileLocation = new Location(mytestfile).getAbsoluteFile();
            DataLoader dataLoader = new DataLoader(theFileLocation.getAbsolutePath());
            Boolean res = dataLoader.ReadSld();
            dataLoader.CloseFile();
            SlideBook7Reader.LOGGER.debug("SlideBook7Reader: isThisType - String: returning: {}", res );
            return res;
        } catch (IOException e) {
            SlideBook7Reader.LOGGER.debug("SlideBook7Reader: isThisType - String: printStackTrace: {}",e);
            e.printStackTrace();
        }

        SlideBook7Reader.LOGGER.debug("SlideBook7Reader: isThisType - String: return false " );

		return false;
	}

    /* @see loci.formats.IFormatReader#isSingleFile(String) */
    @Override
    public boolean isSingleFile(String id) throws FormatException, IOException
    {
        return false;
    }

    private void findAllFiles(Location root, ArrayList<String> files, boolean noPixels)
    {
        String thePath1 = root.getAbsolutePath();
        SlideBook7Reader.LOGGER.debug("findAllFiles on enter: {}", thePath1);
        if (root.isDirectory())
        {
            String[] list = root.list(true);
            for (String file : list)
            {
                Location path = new Location(root, file);
                findAllFiles(path, files,noPixels);
            }
        }
        else
        {
            String thePath = root.getAbsolutePath();
            if(noPixels)
            {
                if(thePath.endsWith("npy")) return;
                if(thePath.endsWith("npyz")) return;
            }
            if(thePath.endsWith("lck")) return;
            if(thePath.endsWith("copy")) return;
            if(thePath.endsWith("dat")) return;
            files.add(thePath);
            SlideBook7Reader.LOGGER.debug("added file: {}", thePath);
        }
    }

    /* @see loci.formats.IFormatReader#getUsedFiles(boolean) */
    @Override
    public String[] getUsedFiles(boolean noPixels)
    {
        FormatTools.assertId(currentId, true, 1);
        if(mDataLoader == null) 
            SlideBook7Reader.LOGGER.error("SlideBook7Reader::getUsedFiles: initFile has not been called yet");
        String theRootDirectory = mDataLoader.GetRootDirectory();
        SlideBook7Reader.LOGGER.debug("theRootDirectory: {}", theRootDirectory);

        ArrayList<String> files = new ArrayList<String>();
        files.add(getCurrentFile());
        Location theRootLocation = new Location(theRootDirectory).getAbsoluteFile();
        findAllFiles(theRootLocation,files,noPixels);
        String[] rtn = files.toArray(new String[files.size()]);
        return rtn;
    }


	/**
	 * @see loci.formats.IFormatReader#openBytes(int, byte[], int, int, int, int)
	 */
	public byte[] openBytes(int no, byte[] buf, int x, int y, int w, int h)
			throws FormatException, IOException
	{
    if(mDataLoader == null) return buf;
		FormatTools.checkPlaneParameters(this, no, buf.length, x, y, w, h);

		int[] zct = FormatTools.getZCTCoords(this, no);
		int bpc = FormatTools.getBytesPerPixel(getPixelType());
        int thePlaneSize = FormatTools.getPlaneSize(this);
		byte[] b = new byte[thePlaneSize];
        String spc = " ";
        SlideBook7Reader.LOGGER.debug("openBytes no: {}, x: {}, y: {}, w: {}, h: {} ", no , x , y , w , h);
        SlideBook7Reader.LOGGER.debug("openBytes bpc: {}, thePlaneSize: {} " , bpc , thePlaneSize);
        SlideBook7Reader.LOGGER.debug("openBytes  ztc: {} {} {} " , zct[2], zct[0], zct[1]);

		mDataLoader.ReadPlane(getSeries(),b, 0, zct[2], zct[0], zct[1]);

		int pixel = bpc * getRGBChannelCount();
		int rowLen = w * pixel;
        SlideBook7Reader.LOGGER.debug("openBytes pixel "+pixel);

		for (int row=0; row<h; row++) {
			System.arraycopy(b, pixel * ((row + y) * getSizeX() + x), buf,
					row * rowLen, rowLen);
		}

		if (isRGB()) {
			int bpp = getSizeC() * bpc;
			int line = w * bpp;
			for (int row=0; row<h; row++) {
				for (int col=0; col<w; col++) {
					int base = row * line + col * bpp;
					for (int bb=0; bb<bpc; bb++) {
						byte blue = buf[base + bpc*(getSizeC() - 1) + bb];
						buf[base + bpc*(getSizeC() - 1) + bb] = buf[base + bb];
						buf[base + bb] = blue;
					}
				}
			}
		}
		return buf;
	}

	// -- Internal FormatReader API methods --
	public void close(boolean fileOnly) throws IOException {
		super.close(fileOnly);
    if(mDataLoader == null) return;
    mDataLoader.CloseFile();
    mDataLoader = null;
  }

    private static void addLine(
            MetadataStore store,
            String lineID,
            int roiIndex,
            int shapeIndex,
            Length strokeWidth,
            double x1,
            double y1,
            double x2,
            double y2)
    {
        store.setLineID(lineID, roiIndex, shapeIndex);

        store.setLineX1(x1, roiIndex, shapeIndex);
        store.setLineY1(y1, roiIndex, shapeIndex);
        store.setLineX2(x2, roiIndex, shapeIndex);
        store.setLineY2(y2, roiIndex, shapeIndex);

        store.setLineStrokeWidth(strokeWidth, roiIndex, shapeIndex);
    }

    protected int addAnnotation(MetadataStore store, CAnnotation70 inAnn, int inCapture, int inRegionIndex, int inRoiManagerRoiIndex)
    {
        if(inAnn.mGraphicType70 == 4) return inRoiManagerRoiIndex;  //EGraphicType.ePoint
        if(inAnn.mGraphicType70 == 5) return inRoiManagerRoiIndex;  //EGraphicType.ePoint
        if(inAnn.mGraphicType70 == 7) return inRoiManagerRoiIndex;  //EGraphicType.ePoint

        String roiID = MetadataTools.createLSID("ROI", inRoiManagerRoiIndex);
        store.setROIID(roiID, inRoiManagerRoiIndex);
        store.setImageROIRef(roiID, inCapture, inRoiManagerRoiIndex);

        store.setROIName("ROI " + inRegionIndex , inRoiManagerRoiIndex);

        String shapeID =MetadataTools.createLSID("Shape", inRoiManagerRoiIndex, 0);
        if(inAnn.mGraphicType70 == 0) //EGraphicType.ePoint
        {
            store.setPointID(shapeID, inRoiManagerRoiIndex, 0);
            CSBPoint <Integer> thePoint1 = inAnn.mVertexes.get(0);
            store.setPointX((double)thePoint1.mX,inRoiManagerRoiIndex, 0);
            store.setPointY((double)thePoint1.mY,inRoiManagerRoiIndex, 0);
        }
        else if(inAnn.mGraphicType70 == 1) //EGraphicType.eLine
        {
            CSBPoint <Integer> thePoint1 = inAnn.mVertexes.get(0);
            CSBPoint <Integer> thePoint2 = inAnn.mVertexes.get(1);
            store.setLineID(shapeID, inRoiManagerRoiIndex, 0);
            store.setLineX1((double)thePoint1.mX,inRoiManagerRoiIndex, 0);
            store.setLineY1((double)thePoint1.mY,inRoiManagerRoiIndex, 0);
            store.setLineX2((double)thePoint2.mX,inRoiManagerRoiIndex, 0);
            store.setLineY2((double)thePoint2.mY,inRoiManagerRoiIndex, 0);
        }
        else if(inAnn.mGraphicType70 == 2) //EGraphicType.eRectangle
        {
            CSBPoint <Integer> thePoint1 = inAnn.mVertexes.get(0);
            CSBPoint <Integer> thePoint2 = inAnn.mVertexes.get(1);
            int left = thePoint1.mX;
            int top = thePoint1.mY;
            int width = thePoint2.mX - thePoint1.mX;
            int height = thePoint2.mY - thePoint1.mY;
            store.setRectangleID(shapeID, inRoiManagerRoiIndex, 0);
            store.setRectangleX((double) left, inRoiManagerRoiIndex, 0);
            store.setRectangleY((double) top, inRoiManagerRoiIndex, 0);
            store.setRectangleWidth((double) width, inRoiManagerRoiIndex, 0);
            store.setRectangleHeight((double) height, inRoiManagerRoiIndex, 0);
            //store.setRectangleText(cellObjectName, inRoiManagerRoiIndex, 0);
            //store.setRectangleTheT(new NonNegativeInteger(roiTime), inRoiManagerRoiIndex, 0);
            //store.setRectangleTheC(new NonNegativeInteger(roiChannel), inRoiManagerRoiIndex, 0);
            //store.setRectangleTheZ(new NonNegativeInteger(roiZSlice), inRoiManagerRoiIndex, 0);
        }
        else if(inAnn.mGraphicType70 == 3) //EGraphicType.ePolygon
        {
            store.setPolygonID(shapeID, inRoiManagerRoiIndex, 0);
            int numVertex = inAnn.mVertexes.size();
            final StringBuilder p = new StringBuilder();

            for (int j=0; j<numVertex; j++) {
                CSBPoint <Integer> thePoint = inAnn.mVertexes.get(j);
                p.append(thePoint.mX);
                p.append(",");
                p.append(thePoint.mY);
                if (j < numVertex - 1) p.append(" ");
            }
            store.setPolygonPoints(p.toString(), inRoiManagerRoiIndex, 0);
        }
        else if(inAnn.mGraphicType70 == 6) // EGraphicType.eCrossHair
        {
            CSBPoint <Integer> thePoint1 = inAnn.mVertexes.get(0);
            double centerX = thePoint1.mX;
            double centerY =  thePoint1.mY;

            double dashSize = 6.0;
            double halfHoleSize = 3.0;

            Length onePixel = new Length(1.0, UNITS.PIXEL);

            int shapeIndex = 0;

            // ============================================================
            // LEFT ARM
            // ============================================================

            double leftInnerLineX = centerX - halfHoleSize - 1.0;
            double leftOuterX     = leftInnerLineX - dashSize;

            // Upper parallel line
            addLine(
                store, shapeID + ":LeftUpper",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                leftInnerLineX, centerY - 1.0,
                leftOuterX,     centerY - 1.0);

            // Lower parallel line
            addLine(
                store, shapeID + ":LeftLower",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                leftInnerLineX, centerY + 1.0,
                leftOuterX,     centerY + 1.0);

            // Inner endpoint pixel
            addLine(
                store, shapeID + ":LeftInnerDot",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                centerX - halfHoleSize - 0.5, centerY,
                centerX - halfHoleSize + 0.5, centerY);

            // Outer endpoint pixel
            addLine(
                store, shapeID + ":LeftOuterDot",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                leftOuterX - 0.5, centerY,
                leftOuterX + 0.5, centerY);


            // ============================================================
            // TOP ARM
            // ============================================================

            double topInnerLineY = centerY - halfHoleSize - 1.0;
            double topOuterY     = topInnerLineY - dashSize;

            // Left parallel line
            addLine(
                store, shapeID + ":TopLeft",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                centerX - 1.0, topInnerLineY,
                centerX - 1.0, topOuterY);

            // Right parallel line
            addLine(
                store, shapeID + ":TopRight",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                centerX + 1.0, topInnerLineY,
                centerX + 1.0, topOuterY);

            // Inner endpoint pixel
            addLine(
                store, shapeID + ":TopInnerDot",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                centerX, centerY - halfHoleSize - 0.5,
                centerX, centerY - halfHoleSize + 0.5);

            // Outer endpoint pixel
            addLine(
                store, shapeID + ":TopOuterDot",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                centerX, topOuterY - 0.5,
                centerX, topOuterY + 0.5);


            // ============================================================
            // RIGHT ARM
            // ============================================================

            double rightInnerLineX = centerX + halfHoleSize ;
            double rightOuterX     = rightInnerLineX + dashSize;

            // Upper parallel line
            addLine(
                store, shapeID + ":RightUpper",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                rightInnerLineX, centerY - 1.0,
                rightOuterX,     centerY - 1.0);

            // Lower parallel line
            addLine(
                store, shapeID + ":RightLower",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                rightInnerLineX, centerY + 1.0,
                rightOuterX,     centerY + 1.0);

            // Inner endpoint pixel
            addLine(
                store, shapeID + ":RightInnerDot",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                centerX + halfHoleSize - 0.5, centerY,
                centerX + halfHoleSize + 0.5, centerY);

            // RIGHT outer endpoint pixel — extend to the right
            addLine(
                store, shapeID + ":RightOuterDot",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                rightOuterX,       centerY,
                rightOuterX + 1.0, centerY);

            // ============================================================
            // BOTTOM ARM
            // ============================================================

            double bottomInnerLineY = centerY + halfHoleSize ;
            double bottomOuterY     = bottomInnerLineY + dashSize;

            // Left parallel line
            addLine(
                store, shapeID + ":BottomLeft",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                centerX - 1.0, bottomInnerLineY,
                centerX - 1.0, bottomOuterY);

            // Right parallel line
            addLine(
                store, shapeID + ":BottomRight",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                centerX + 1.0, bottomInnerLineY,
                centerX + 1.0, bottomOuterY);

            // Inner endpoint pixel
            addLine(
                store, shapeID + ":BottomInnerDot",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                centerX, centerY + halfHoleSize - 0.5,
                centerX, centerY + halfHoleSize + 0.5);

            // BOTTOM outer endpoint pixel — extend downward
            addLine(
                store, shapeID + ":BottomOuterDot",
                inRoiManagerRoiIndex, shapeIndex++, onePixel,
                centerX, bottomOuterY,
                centerX, bottomOuterY + 1.0);




        }
        else if(inAnn.mGraphicType70 == 8) //EGraphicType.eEllipse
        {
            CSBPoint <Integer> thePoint1 = inAnn.mVertexes.get(0);
            CSBPoint <Integer> thePoint2 = inAnn.mVertexes.get(1);
            int theCenterX = (thePoint2.mX + thePoint1.mX)/2;
            int theCenterY = (thePoint2.mY + thePoint1.mY)/2;
            int theRadiusX = (thePoint2.mX - thePoint1.mX)/2;
            int theRadiusY = (thePoint2.mY - thePoint1.mY)/2;
            store.setEllipseID(shapeID, inRoiManagerRoiIndex, 0);
            store.setEllipseX((double) theCenterX, inRoiManagerRoiIndex, 0);
            store.setEllipseY((double) theCenterY, inRoiManagerRoiIndex, 0);
            store.setEllipseRadiusX((double) theRadiusX, inRoiManagerRoiIndex, 0);
            store.setEllipseRadiusY((double) theRadiusY, inRoiManagerRoiIndex, 0);
        }
        inRoiManagerRoiIndex++;
        return inRoiManagerRoiIndex;
    }

	/* @see loci.formats.FormatReader#initFile(String) */
	protected void initFile(String id) throws FormatException, IOException {
		super.initFile(id);

		try {
            if(mDataLoader == null) mDataLoader  = new DataLoader(Location.getMappedId(id));
            Boolean res; 
            res = mDataLoader.LoadMetadata();
            if(!res)
            {
                Exception e = new Exception("Could not load metadata");
                throw new FormatException("Could not load metadata", e);
            }

			// read basic meta data
			int numCaptures = mDataLoader.GetNumCaptures();
			int[] numPositions = new int[numCaptures];
			int[] numTimepoints = new int[numCaptures];
			int[] numZPlanes = new int[numCaptures];
			int[] numChannels = new int[numCaptures];
			for (int capture=0; capture < numCaptures; capture++) {
                CImageGroup theCurrentImageGroup = mDataLoader.GetImageGroup(capture);

				numPositions[capture] = theCurrentImageGroup.GetNumPositions();
				numTimepoints[capture] = theCurrentImageGroup.GetNumTimepoints() / numPositions[capture];
				numZPlanes[capture] = theCurrentImageGroup.GetNumPlanes();
				numChannels[capture] = theCurrentImageGroup.GetNumChannels();
                SlideBook7Reader.LOGGER.debug("capture: "+capture);
                SlideBook7Reader.LOGGER.debug("numPositions[capture]: "+numPositions[capture]);
                SlideBook7Reader.LOGGER.debug("numTimepoints[capture]: "+numTimepoints[capture]);
                SlideBook7Reader.LOGGER.debug("numZPlanes[capture]: "+numZPlanes[capture]);
                SlideBook7Reader.LOGGER.debug("numChannels[capture]: "+numChannels[capture]);
			}

			core.clear();

			// set up basic meta data
			for (int capture=0; capture < numCaptures; capture++) {
                CImageGroup theCurrentImageGroup = mDataLoader.GetImageGroup(capture);
				CoreMetadata ms = new CoreMetadata();
				core.add(ms);
				setSeries(capture);
				ms.sizeX = theCurrentImageGroup.GetNumColumns();
				//if (ms.sizeX % 2 != 0) ms.sizeX++;
				ms.sizeY = theCurrentImageGroup.GetNumRows();
                SlideBook7Reader.LOGGER.debug("ms.sizeX: "+ms.sizeX);
                SlideBook7Reader.LOGGER.debug("ms.sizeY: "+ms.sizeY);
				ms.sizeZ = numZPlanes[capture];
				ms.sizeT = numTimepoints[capture] * numPositions[capture]; 
				ms.sizeC = numChannels[capture];
                SlideBook7Reader.LOGGER.debug("ms.sizeT: "+ms.sizeT);
                SlideBook7Reader.LOGGER.debug("ms.sizeC: "+ms.sizeC);
				int bytes = theCurrentImageGroup.GetBytesPerPixel();
                SlideBook7Reader.LOGGER.debug("initFile: bytes: " + bytes);
				if (bytes % 3 == 0) {
					ms.sizeC *= 3;
					bytes /= 3;
					ms.rgb = true;
				}
				else ms.rgb = false;

				ms.pixelType = FormatTools.pixelTypeFromBytes(bytes, false, true);
                SlideBook7Reader.LOGGER.debug("initFile: ms.pixelType: {}", ms.pixelType);
				ms.imageCount = ms.sizeZ * ms.sizeT;
				if (!ms.rgb) 
					ms.imageCount *= ms.sizeC;
				ms.interleaved = true;
				ms.littleEndian = true;
				ms.dimensionOrder = "XYCZT";
				ms.indexed = false;
				ms.falseColor = false;
			}
			setSeries(0);

			// fill in meta data
			MetadataStore store = makeFilterMetadata();
			MetadataTools.populatePixels(store, this, true);

			// add extended meta data
			if (getMetadataOptions().getMetadataLevel() != MetadataLevel.MINIMUM)
			{
				
				// set instrument information
				String instrumentID = MetadataTools.createLSID("Instrument", 0);
				store.setInstrumentID(instrumentID, 0);

				// set up extended meta data
                int roiManagerRoiIndex = 0;
				for (int capture=0; capture < numCaptures; capture++) {
                    CImageGroup theCurrentImageGroup = mDataLoader.GetImageGroup(capture);
                    // annotation roi's

                    setSeries(capture);
                    int theAnnoSize = 0;
                    if (theCurrentImageGroup.mAnnotationList != null)
                        theAnnoSize = theCurrentImageGroup.mAnnotationList.size();
                    for(int theAnnoIndex = 0; theAnnoIndex < theAnnoSize; theAnnoIndex++)
                    {
                        CImageGroup.CAnnotations theAnno = theCurrentImageGroup.mAnnotationList.get(theAnnoIndex);
                        for(int theCubeIndex=0; theCubeIndex < theAnno.mCubeAnnotationList.size(); theCubeIndex++)
                        {
                            CCubeAnnotation70 theCubeAnno = theAnno.mCubeAnnotationList.get(theCubeIndex);
                            SlideBook7Reader.LOGGER.debug("about to add annotation for capture: {}, roiManagerRoiIndex: {} mGraphicType {}", capture, roiManagerRoiIndex,theCubeAnno.mAnn.mGraphicType70);
                            roiManagerRoiIndex = addAnnotation(store,theCubeAnno.mAnn,capture,theCubeAnno.mRegionIndex,roiManagerRoiIndex);
                        }
                    }

					// link Instrument and Image
					store.setImageInstrumentRef(instrumentID, capture);

					// set image name
					String imageName = theCurrentImageGroup.GetName();
					store.setImageName(imageName, capture);

					// set description
					String imageDescription = theCurrentImageGroup.GetInfo();
					store.setImageDescription(imageDescription, capture);

					// set voxel size per image (microns)
					double voxelsize = theCurrentImageGroup.GetVoxelSize();
                      SlideBook7Reader.LOGGER.debug("initFile: voxelsize: {}", voxelsize);
					Length physicalSizeX = FormatTools.getPhysicalSizeX(voxelsize);
					Length physicalSizeY = FormatTools.getPhysicalSizeY(voxelsize);
					if (physicalSizeX != null) {
						store.setPixelsPhysicalSizeX(physicalSizeX, capture);
					}
					if (physicalSizeY != null) {
						store.setPixelsPhysicalSizeY(physicalSizeY, capture);
					}
                    SlideBook7Reader.LOGGER.debug("initFile: physicalSizeX: {}", physicalSizeX);
                    SlideBook7Reader.LOGGER.debug("initFile: physicalSizeY: {}", physicalSizeY);
					double stepSize = 0;
					if (numZPlanes[capture] > 1) {
						stepSize = theCurrentImageGroup.GetInterplaneSpacing();
					}
                    SlideBook7Reader.LOGGER.debug("initFile: stepSize: {}", stepSize);

					Length physicalSizeZ = FormatTools.getPhysicalSizeZ(stepSize);
					if (physicalSizeZ != null) {
						store.setPixelsPhysicalSizeZ(physicalSizeZ, capture);
					}

					int imageIndex = 0;
					// if numPositions[capture] > 1 then we have a montage
					for (int timepoint = 0; timepoint < numTimepoints[capture]; timepoint++) {
						int deltaT = theCurrentImageGroup.GetElapsedTime(timepoint);
						for (int position = 0; position < numPositions[capture]; position++) {
							for (int zplane = 0; zplane < numZPlanes[capture]; zplane++) {
								for (int channel = 0; channel < numChannels[capture]; channel++, imageIndex++) {
									// set elapsed time
									store.setPlaneDeltaT(new Time(deltaT, UNITS.MILLISECOND), capture, imageIndex);

									// set exposure time
									int expTime = theCurrentImageGroup.GetExposureTime(channel);
									store.setPlaneExposureTime(new Time(new Double(expTime), UNITS.MILLISECOND), capture, imageIndex);

									// set tile xy position
									double numberX = theCurrentImageGroup.GetXPosition( position);
									Length positionX = new Length(numberX, UNITS.MICROMETRE);
                                    SlideBook7Reader.LOGGER.debug("initFile: positionX: {}", numberX);
									store.setPlanePositionX(positionX, capture, imageIndex);
									double numberY = theCurrentImageGroup.GetYPosition(position);
									Length positionY = new Length(numberY, UNITS.MICROMETRE);
									store.setPlanePositionY(positionY, capture, imageIndex);
                                    SlideBook7Reader.LOGGER.debug("initFile: positionY: {}", numberY);

									// set tile z position
									double positionZ = theCurrentImageGroup.GetZPosition(position, zplane);
									Length zPos = new Length(positionZ, UNITS.MICROMETRE);
									store.setPlanePositionZ(zPos, capture, imageIndex);
                                    SlideBook7Reader.LOGGER.debug("initFile: positionZ: {}", positionZ);
								}
							}
						}
					}

					// set channel names
					for (int channel = 0; channel < numChannels[capture]; channel++) {
						String theChannelName = theCurrentImageGroup.GetChannelName(channel);
						store.setChannelName(theChannelName.trim(), capture, channel);
					}
				}

				// populate Objective data
				int objectiveIndex = 0;
				for (int capture = 0; capture < numCaptures; capture++) {
          CImageGroup theCurrentImageGroup = mDataLoader.GetImageGroup(capture);
					// link Objective to Image
					String objectiveID = MetadataTools.createLSID("Objective", 0, objectiveIndex);
					store.setObjectiveID(objectiveID, 0, objectiveIndex);
					store.setObjectiveSettingsID(objectiveID, capture);

					String objective = theCurrentImageGroup.GetLensName();
					if (objective != null) {
						store.setObjectiveModel(objective, 0, objectiveIndex);
					}
					store.setObjectiveCorrection(MetadataTools.getCorrection("Other"), 0, objectiveIndex);
					store.setObjectiveImmersion(MetadataTools.getImmersion("Other"), 0, objectiveIndex);
					double magnification = theCurrentImageGroup.GetMagnification();
					if (magnification > 0) {
						store.setObjectiveNominalMagnification(magnification, 0, objectiveIndex);
					}
					objectiveIndex++;
				}
			}
		}
		catch (Exception e) {
      e.printStackTrace();
		}
	}
}
