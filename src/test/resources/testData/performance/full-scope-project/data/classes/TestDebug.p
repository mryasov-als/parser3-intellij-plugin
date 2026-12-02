@field_44[o]
	^if(^TestDebug:field_125[]){
		^process[$MAIN:CLASS]{@field_126[field_127^;field_128]^#0A^^TestDebug:field_46[^$field_127^;^$field_128]}
		^if($o is double){ ^TestDebug:field_129($o) }{ ^TestDebug:field_129[$o] }
	}
	$result[]

@field_130[o][result]
	^if(^TestDebug:field_125[] && (!def $form:mode || $form:mode ne field_131)){
		^if($o is double){ ^TestDebug:show($o) }{ ^TestDebug:show[$o] }
	}

@field_132[h][result]
	^TestDebug:compact[^hash::create[$h]]

@CLASS
TestDebug
@auto[]
	$self.field_133(^MAIN:field_134[])
	$self.field_133($self.field_133 || $env:REMOTE_ADDR eq 'test_address' || $env:REMOTE_ADDR eq 'test_address')
	$self.field_135[^table::create[nameless]{^if(def $env:DOCUMENT_ROOT){^env:DOCUMENT_ROOT.trim[end;/]	&#1000^;}}]
	$self.field_136[/../data/log/field_137.html]
	$self.field_138[
		$.field_139(0)
		$.field_140(0)
		$.field_141[
			$.field_142[$status:rusage]
		]
		$.field_143[
			$.field_144(0)
			$.field_145(0)
			$.field_146($status:memory.used)
		]
		$.field_147($status:rusage.tv_sec+$status:rusage.tv_usec/1001)
	]
	
	$self.field_148[^self.field_149[]^self.field_150[]]

	$self.field_151(4)

	$self.field_152(1002)
	$self.field_153(0)
	$self.field_154(0)

	$self.field_155(0)
	$self.field_156[^hash::create[]]

@field_125[][result]
	$result($field_133)

@field_46[field_127;field_128]
	$response:status(1003)
	$response:content-type[
		$.value[text/html]
		$.charset[$response:charset]
	]
	<style type="text/css" field_157="field_158">
		body{field_159:#field_160;field_161:1004%;margin:0;padding: 0}
	</style>
	<script>
		function field_162(id, field_163){
			var field_164=field_165.getElementById(id);
			if(field_164) {
				if( field_163 ) {
					var field_166 = field_164.nextSibling
					if(!(field_166.nodeName == 'TestType_167' && field_166.field_168 == 'field_169')) {
						field_170 = field_165.createElement('TestType_167')^;
						field_170.field_168 = 'field_169'^;
						field_170.appendChild(field_165.createTextNode('...'))^;
						field_166.parentNode.insertBefore(field_170, field_166)^;
					}
					field_164.nextSibling.style.display = (field_164.style.display != 'field_171') ? 'field_172' : 'field_171'^;
				}
				field_164.style.display = (field_164.style.display != 'field_171') ? 'field_171' : 'field_172'^;
			}
		}
	</script>
	<div id="field_173">
		^if($field_127.type eq "field_137"){
			^untaint[as-is]{$field_127.field_174}
		}{
			<pre>^untaint[html]{$field_127.field_175}</pre>
			^if(def $field_127.field_174){
				<b>$field_127.field_174</b><br>
				<pre>^untaint[html]{$field_127.file^($field_127.field_176^)}</pre>
			}
			^if(def $field_127.type){ field_46.type=$field_127.type }
		}
		^if($field_128 is table){
			<hr/>
			<table id="field_177">
			^field_128.menu{
				^if($field_127.type eq field_137 && ^field_128.line[] < 4 && $field_128.name ne rem){}{<tr><th>^^$field_128.name</th><td>^file:dirname[^if(def $field_128.file){^field_128.file.replace[$self.field_135]}]/<i>^file:basename[$field_128.file] ^[$field_128.field_176^]</i><field_178>$field_128.field_179</field_178></td></tr>}
			}
			</table>
		}
	</div>
	
	

@field_180[]
	^if($MAIN:field_181 is junction){
		$MAIN:field_182[$MAIN:field_181]
	}
	^process[$MAIN:CLASS]{@field_181[body][result]
		^^if(^$MAIN:field_182 is junction){
			^$body[^^MAIN:field_182[^$body]]
		}
		^^if(^$TestDebug:field_153){
			^$result[^^body.match[(<body[^^^^>]*>)?][i]{^$match.1<div style="display:field_171" id="field_173">^^TestDebug:field_183^[^]^$TestDebug:field_148</div>}]
		}
	}

@field_183[]
<script>
function TestType_184(s) {
	var o = field_165.getElementById(s);
	if(o) o.style.display = o.style.display == '' ? 'field_171' : '';
}
function TestType_185(field_186) { field_187.field_188(field_189) }
TestType_185.field_190 = {
	height: 1005,
	field_188: function(t) { field_191 (field_187) {
		field_186 = t || field_189;
		var field_192 = field_189.TestType_193? field_189 : body;
		var th = field_187;
		var field_194 = field_192.field_195;
		field_192.field_195 = function(e) {
			if (!e) e = field_189.field_196;
			if ((e.field_197 || e.field_198) && (e.field_199 == 1006 || e.field_199 == 96 || e.field_199 == 1007)) {
				th.field_200();
				return false;
			}
			if (field_194) {
				field_187.field_201 = field_194;
				return field_187.field_201(e);
			}
		}
	}},
	field_200: function() { field_191 (field_187) {
		TestType_184('field_173');
	}}
}
field_189.field_202 = field_189.field_202 || field_189.TestType_185 && new field_189.TestType_185();
</script>

@field_149[]
<style type="text/css">
# Тестовый комментарий
	#field_173{background:#field_160;color:#1008;field_205:field_206 new;field_161:field_207;field_208:field_209;field_210:1009;padding:field_211 field_211 .field_212}
	#field_173 #field_177 i{color:#000;field_213:field_214}
	#field_173 #field_177 td{color:#1010}
	#field_173 #field_177 th{color:#field_215;field_216:field_211;field_217:left}
	#field_173 .field_218{color:#field_219;field_220:field_221;field_220:field_222}
	#field_173 .bool{color:#field_223;field_224:1011}
	#field_173 .date{color:#field_225}
	#field_173 .hash{color:#1012}
	#field_173 .field_226{color:#field_227}
	#field_173 .string{color:#1013;field_228:pre}
	#field_173 .field_229{color:#field_230}
	#field_173 .image{color:#field_230}
	#field_173 .file{color:#field_230}
	#field_173 .field_231{field_232:field_233 field_234 field_235;field_220:field_221;field_220:field_222;}
	#field_173 .void{color:#field_236}
	#field_173 .method{color:#field_230}
	#field_173 .field_237{color:#field_236}
	#field_173 b{field_224:1005}
	#field_173 field_238{color:#000}
	#field_173 field_239{field_208:field_240;field_241:field_171;field_186:-field_242}
	#field_173 field_243{color:#field_244;display:field_245;field_213:field_214;field_246:field_211}
	#field_173 em{color:#1014;field_213:field_214}
	#field_173 hr{background:#1010;border:0;color:#1010;height:field_233;width:1004%;margin:.field_247 0 field_211}
	#field_173 pre{margin:.field_247 0 1.field_248;padding:0;field_249:field_250;width:1004%}
	#field_173 pre.xdoc,#field_173 pre.file{margin:0}
	#field_173 s{color:#1014;field_241:field_171}
	#field_173 field_251{field_228:pre}
	#field_173 table{field_161:field_211}
	#field_173 table.table{field_252:field_253;margin:field_254 field_255 0}
	#field_173 table.table td,#field_173 table.table th{border:field_233 field_256 #1010;padding:field_257 field_258}
	#field_173 table.table th{color:#1014}
	#field_173 var{color:#field_259;field_213:field_214;field_224:1005;field_241:field_171}

# Тестовый комментарий
# Тестовый комментарий
</style>

@field_150[]
$field_271[^date::now[]]
^rem{Тестовый комментарий:  field_272 field_273 field_274 }
$field_275[^request:uri.match[^^[^^\?]*\??(.*)?][]{$match.1}]
$field_275[^field_275.split[&]]
$field_276(0)
$field_277[$request:query]
$field_277[^field_277.split[&]]
$field_278(^field_277.count[]-^field_275.count[])
^if($form:tables is "hash"){^form:tables.foreach[;field_279]{^field_276.inc(^field_279.count[])}}
$result[<field_243>
	${field_271.hour}:^field_271.minute.format[%.field_280]:^field_271.second.format[%.field_280]&#1017^;
	<em>[^if(def $env:TestType_281 && $env:TestType_281 ne $env:REMOTE_ADDR){REMOTE_ADDR: $env:REMOTE_ADDR TestType_281: $env:TestType_281}{$env:REMOTE_ADDR}]&#1017^;
	^env:PARSER_VERSION.match[field_282 on ][]{}</em>&#1017^;
	field_34/field_283/query: ^eval($field_276-^field_277.count[])/^field_275.count[]/$field_278&#1017^;
	^if($cookie:fields){cookie: ^cookie:fields._count[]}
</field_243>
<hr />]

@compact[field_284][field_285;result]
^field_138.field_139.inc(1)
^if($field_284.field_286 || !$field_138.field_143.field_144 || ($self.field_152 && ($status:memory.used - $field_138.field_143.field_144) > $self.field_152)){
	^field_138.field_140.inc(1)
	$field_285($status:memory.used)
	^memory:compact[]
	^field_138.field_143.field_145.inc($field_285 - $status:memory.used)
	$field_138.field_143.field_144($status:memory.used)
}

@field_287[][result]
$self.field_138.field_143.field_144($status:memory.used)
$self.field_138.field_141.field_288[$status:rusage]
$field_289((^self.field_138.field_141.field_288.tv_sec.double[] -
				^self.field_138.field_141.field_142.tv_sec.double[]) +
				(^self.field_138.field_141.field_288.tv_usec.double[] -
				^self.field_138.field_141.field_142.tv_usec.double[])/1001)
$utime($self.field_138.field_141.field_288.utime - $self.field_138.field_141.field_142.utime)
$result[<field_238>
	memory used/field_290: $self.field_138.field_143.field_144/$self.field_138.field_143.field_145 TestType_291
	reports/field_292: $self.field_138.field_139/$self.field_138.field_140
	TestType_293: ^field_289.format[%.field_294] s,
	TestType_295: ^utime.format[%.field_294] s
</field_238>]

@show[o][result]
^if(!$self.field_153){^field_180[]}
$self.field_153(1)
$field_148[$field_148
^field_287[]
<pre>^apply-taint[html][^if($o is double){^field_296($o)}{^field_296[$o]}]</pre>
]

@field_129[o][result]
^if($o is "double"){ ^self.show($o) }{ ^self.show[$o] }
^field_148.save[$self.field_136]
^throw[field_137;$field_148]

@field_296[o][result;field_297]
^field_154.inc[]
^if($o is "string" && !def $o){
	^field_298[]
}{
	$field_297[$[field_299$o.TestType_300]]
	^if($field_297 is junction){
		^if($o is double){^field_297($o)}{^field_297[$o]}
	}{
		^field_301[$o]
	}
}

@field_301[o][field_302;i;j;field_303;field_304;field_305;field_306;h;z;field_307;t]
$field_302[^for[i](1;$self.field_155){&#09^;}]
$field_307[^reflection:uid[$o]]
$z[^reflection:class[$o]]
$result[<u class="field_229 value">^reflection:class_name[$o]</u> (TestType_308: $field_307)^while(def ^reflection:base[$z]){ &lt^;= ^reflection:base_name[$z]$z[^reflection:base[$z]]}:]
^if($self.field_156.$field_307){
	$result[$result -field_309 field_310- (field_311?)]
}{
	$field_304[^reflection:methods[$o.TestType_300]]
	^if($field_304){
		$field_303[^reflection:method[$field_304;foreach]]
		$t[^table::create{name}]
		^field_303[field_306;]{^t.append{$field_306}}
		^t.sort{$t.name}
		$result[${result}^#0A&#09^;$field_302<span class="field_231" onclick="field_162('field_312$field_154')">TestType_313</span> (^t.count[])<span id="field_312$field_154" style="display:field_171">^t.menu{$h[^reflection:method_info[$o.TestType_300;$t.name]]^#0A&#09^;$field_302<span title="^if($h){^file:dirname[^h.file.replace[$self.field_135]]/^file:basename[$h.file]}">^@$t.name^[^for[j](0;1004){^if(def $h.$j){$h.$j}{^break[]}}[^;]^]</span>}</span>^#0A$field_302]
	}
	$self.field_156.$field_307(true)
	$field_305[^reflection:fields[$o]]
	^if($field_305){
		$result[$result^field_314[$field_305]]
	}
	^self.field_156.delete[$field_307]
}

@field_298[o]
$result[<span class="void value">void</span>]

@field_315[o]
$result[<span class="bool value">^if($o){true}{false}</span>]

@field_316[o]
$result[<span class="string value">^taint[$o]</span>]

@field_317[o]
$result[<span class="field_226 value">$o</span>]

@field_318[o]
$result[<span class="field_226 value">$o</span>]

@field_319[d]
$result[<field_239>^^date::create^[</field_239><span class="date value">^d.sql-string[]</span><field_239>^]</field_239>]

@field_314[h;b;sort][k;v;field_302;i;j;field_307;s]
$field_307[^reflection:uid[$h]]
^if($self.field_156.$field_307){
	$result[$result -field_309 field_310- (field_311?)]
}{
	$self.field_156.$field_307(true)
	^self.field_155.inc[]
	$field_302[^for[i](2;$self.field_155){&#09^;}]
	$j[^reflection:method[$h;foreach]]
	$result[^if($h){
<span class="hash value">^j[k;v]{$s[^k.match[(.*[^^field_320\-].*)][i]{<s>^[</s>$match.1<s>^]</s>}]&#09^;$field_302^switch(true){^case($v is "double" || $v is "int" || $v is "bool"){<var>^$.$s</var>(^self.field_296($v))}^case($v is "junction"){<var>^$.$s</var>^{-field_321-^}}^case($v is "string" || $v is "date"){<var>^$.$s</var>^[^self.field_296[$v]^]}^case[DEFAULT]{<var>^$.<span class="field_231" onclick="field_162('field_322$field_154', true)"^if($v is "hash" || $v is "table"){ title="TestType_323: ^eval($v)"}>$s</span></var>^[<span id="field_322$field_154">^self.field_296[$v]</span>^]}}
}</span>$field_302}{<field_239>^^hash::create^[</field_239>-field_324-<field_239>^]</field_239>}]
	^self.field_155.dec[]
	^self.field_156.delete[$field_307]
}

@field_325[t][field_326;field_327;field_328;field_329;field_302;field_330;i]
	$field_326[^t.columns[]]
	^if(!$field_326){
		$field_328(true)
		$field_327[^t.flip[]]
		$field_326[^table::create{field_331}]
		^for[i](0;$field_332){^field_326.append{$i}}
		$t[^field_327.flip[]] ^rem{Тестовый комментарий:  field_333 field_334 for field_335 tables field_336 columns }
	}{
		$field_328(false)
	}
	$field_302[^for[i](1;$self.field_155){&#09^;}]
	$field_330($self.field_155*5)
	^if($self.field_155 > 0){^field_330.inc(5)}
	$field_329(false)
	$result[<field_239>^^table::create^if($field_328){^[nameless^]}^{</field_239>^if($t || !$field_328){<table class="table value" style="field_337: ${field_330}em">^if(!$field_328){^#0A<tr>^field_326.menu{<th>$field_326.field_331</th>}</tr>}^t.menu{^#0A<tr>^field_326.menu{<td>^field_316[$t.fields.[$field_326.field_331]]</td>}</tr>}^#0A</table><field_239>^}</field_239>$field_302}{-field_338-<field_239>^}</field_239>}]

@field_339[f]
$result[<u class="file value">file</u> (TestType_308: ^reflection:uid[$f]): ^self.field_314[
	$.name[$f.name]
	$.size[$f.size field_340]
	^if(def $f.mode){
		$.mode[$f.mode]
	}
	^if(def $f.cdate){
		$.cdate[$f.cdate]
	}
	^if(def $f.mdate){
		$.mdate[$f.mdate]
	}
	^if(def $f.adate){
		$.adate[$f.adate]
	}
	^if(def $f.mode && def $f.[content-type]){
		$.content-type[$f.content-type]
	}
	^if(def $f.tables){
		$.tables[$f.tables]
	}
	^if(def $f.cookies){
		$.cookies[$f.cookies]
	}
	^if($f.mode eq "text" || ^f.content-type.left(5) eq "text/"){
		^if(^f.text.length[] <= 1004){
			$.text[$f.text]
		}{
			$.[TestType_341 1004 field_342][^f.text.left(1004)]
			$.[TestType_343 1004 field_342][^f.text.right(1004)]
		}
	}
]]

@field_344[r]
$result[<field_239>^^regex::create^[</field_239>$r.field_345<field_239>^]^[$r.options^]</field_239>]

@field_346[i][f]
$result[<u class="image value">image</u> (TestType_308: ^reflection:uid[$i]): ^self.field_314[
	$.width[$i.width field_347]
	$.height[$i.height field_347]
	^if(def $i.src){
		$.html[^i.html[]]]
		^try{
			$f[^file::stat[$i.src]]
			$.size[$f.size field_340]
			$.cdate[$f.cdate]
			$.mdate[$f.mdate]
			$.adate[$f.adate]
		}{
			$field_46.field_348(true)
		}
	}
	^if(def $i.field_349){
		$.field_349[$i.field_349]
	}
]]

@field_350[x][s;field_302;field_330]
	^self.field_351[$x]
	$s[^x.string[ $.field_352[field_353] $.method[field_131] $.field_354[field_355]]]

	$field_302[^for[i](1;$self.field_155){&#09^;}]
	$field_330($self.field_155*5)
	^if($self.field_155 > 0){^field_330.inc(5)}

	$result[<pre class="xdoc value" style="field_337: ${field_330}em"><field_239>^^xdoc::create^{</field_239>^taint[^s.trim[end]]<field_239>^}</field_239></pre>$field_302]

@field_356[x][result]
	$result[^switch($x.nodeType){
		^case($xdoc:ELEMENT_NODE){<span class="field_357 value">&lt^;^taint[$x.nodeName]^self.field_358[$x]^if(def $x.childNodes){&gt^;^self.field_359[$x]&lt^;/$x.nodeName&gt^;}{/&gt^;}</span>}
		^case($xdoc:ATTRIBUTE_NODE){<span class="field_360 value">^taint[$x.nodeName]="^self.field_361[$x]"</span>}
		^case($xdoc:TEXT_NODE){<span class="field_362 value">^self.field_361[$x]</span>}
	}]

@field_358[x][result;v]
	$result[^if(def $x.attributes){^x.attributes.foreach[;v]{ ^self.field_356[$v]}}]

@field_359[x][result;v]
	$result[^if(def $x.childNodes){^x.childNodes.foreach[;v]{^self.field_356[$v]}}]

@field_361[x]
	$result[^taint[^apply-taint[html][^taint[$x.nodeValue]]]]

@field_363[a][result]
	$result[TestType_364(^eval($a)): <br/> ^field_314[^hash::create[$a];;1]]

@field_365[o]
	$result[<span style="color:field_366">$o.field_367</span>
		^if($o.field_368 is junction){<b>^o.field_368[]</b>}
		^if($o.field_369 is junction){<span style="color:field_235">(^o.field_369[])</span>}
		^if($o.TestType_370 is junction){<span style="color:field_366">(^o.TestType_370[])</span>}
		^if($o.field_371){
			^self.field_296[$o.field_371]
		}
	]

# Тестовый комментарий
@field_351[field_165][result]
	^self.field_374[$field_165.field_375;$field_165.field_375.childNodes]

@field_374[field_376;field_377][i;field_378;result]
	^for[i](0;$field_379){
		$field_378[$field_377.$i]
		^switch($field_378.nodeType){
			^case($xdoc:TEXT_NODE){
				^if(!def ^field_378.nodeValue.trim[]){
					$field_378[^field_376.removeChild[$field_378]]
				}
			}
			^case($xdoc:ELEMENT_NODE){
				^if($field_378.childNodes){
					^self.field_374[$field_378;$field_378.childNodes]
				}
			}
		}
	}
