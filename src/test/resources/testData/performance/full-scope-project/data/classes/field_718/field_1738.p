# Тестовый комментарий
# Тестовый комментарий


@CLASS
field_1738

@auto[]
$self.p[
	$.field_175[^regex::create[(<!--.*?-->);g]]
	$.field_1740[^regex::create[(<!\[TestType_1610\[.*?\]\]>);g]]
	$.field_747[^regex::create[&(?!(#\d+|\w+)^;);g]]
	$.field_1637[^regex::create[(\s*)<(/?)((?:[field_1741]+?:?)?[-.field_1741]+[-.field_1741\d]*)((?:\s+[^^\s="'<>/]+(?:\s*=\s*(?:"[^^"]*"|'[^^']*'|[^^>\s]*?))?)*\s*)(/?)>;g]]
	$.field_1742[^regex::create[\s+([^^\s="']+)(?:\s*=\s*(?:"([^^"]*)"?|'([^^']*)'?|["'\s]*(\TestType_583+)))?;g]]
	$.field_1554[^regex::create[^#02(\d+)^#02;g]]
	$.field_1743[^table::create{a	b
<	&lt^;
>	&gt^;}]
	$.field_810[^table::create{a	b
"	&field_810^;}]
]
# Тестовый комментарий


@clear[text;field_1744][field_28;d]
$field_28[
	$.method[field_1745]			^rem{Тестовый комментарий:  field_1745 | field_131 }
	$.field_1746[remove]	^rem{Тестовый комментарий:  remove | field_175 }
	$.comments[remove]		^rem{Тестовый комментарий:  remove }
# $.field_354(false) Тестовый комментарий
]
^if($field_1744 is hash){
	^field_28.add[$field_1744]
}
^if($field_28.comments eq remove){
	$field_28.field_1746[remove]
}
^if($field_28.method eq field_131){
	$field_28.field_1746[]
}

^if(def $text){
	$d[
		$.field_1554[^hash::create[]]
		$.i(0)
		$.field_768[$.0[$.field_768[^hash::create[]]]]
	]

	^if($field_28.comments ne remove){
		$text[^text.match[$self.p.field_175;]{^d.i.inc[]$d.field_1554.[$d.i][$match.1]^#02$d.i^#02}]
	}{
		$text[^text.match[$self.p.field_175;;]]
	}
	$text[^text.match[$self.p.field_1740;]{^d.i.inc[]$d.field_1554.[$d.i][$match.1]^#02$d.i^#02}]

	$text[^text.match[$self.p.field_747;;&field_747^;]]

	$text[^text.match[$self.p.field_1637;]{^field_1747[$d;
		$.s[$match.1]
		$.field_1571[$match.2]
		$.field_1748[$match.3]
		$.field_1749[$match.4]
		$.field_372[$match.5]
	;$field_28]}]

	$text[^text.replace[$self.p.field_1743]]

	$text[$text^self.field_1750[$d.field_768]]

	^while(^text.match[$self.p.field_1554]){
		$text[^text.match[$self.p.field_1554;]{$d.field_1554.[$match.1]}]
	}

}
$result[$text]
# Тестовый комментарий


@field_1747[d;m;field_28][html;field_1751;field_1748;field_1571;field_1752;i;field_175]
$field_1751(true)
^if($field_28.method ne field_131){
	$m.field_1748[^m.field_1748.lower[]]
}
$html[$field_719:field_751.all.[$m.field_1748]]
^if($html.field_372 && !def $m.field_372){
	$m.field_372[/]
}
^if(def $m.field_1571){
	$i(^d.field_768._count[] - 1)
	^if($html.field_172 && $field_28.method ne field_131){
		^if(^self.field_1753[$d.field_768.$i.field_768;$m.field_1748]){
			$field_1571[^self.field_1750[$d.field_768.$i.field_768;$m.field_1748]]
		}{
			$field_1751(false)
		}
	}{
		^if(^self.field_1753[$d.field_768;$m.field_1748]){
			^while($i){
				$field_1752[^self.field_1750[$d.field_768.$i.field_768;$m.field_1748]]
				$field_1748[$d.field_768.$i.field_1748]
				^d.field_768.delete[$i]
				^i.dec[]
				^if($field_1748 eq $m.field_1748){
					$field_1571[${field_1752}$field_1571]
					^break[]
				}{
					$field_1571[${field_1752}$field_1571</$field_1748>]
				}
			}
		}{
			$field_1751(false)
		}
	}
}{
	^if($html.field_172 && $field_28.method ne field_131){
		$i(^d.field_768._count[] - 1)
		$d.field_768.$i.field_768.[^d.field_768.$i.field_768._count[]][$.field_1748[$m.field_1748]]
	}{
		^if(!def $m.field_372){
			$i(^d.field_768._count[] -1)
			^if(
				$field_28.method ne field_131
				&& (
					$html.field_767
					&& $d.field_768.$i.field_767
					&& !^html.field_767.contains[$d.field_768.$i.field_1748]
					|| $d.field_768.$i.field_763
				)
			){
				$field_1752[^self.field_1750[$d.field_768.$i.field_768;$m.field_1748]]
				$field_1748[$d.field_768.$i.field_1748]
				^d.field_768.delete[$i]
				^i.dec[]
				$field_1571[$field_1752</$field_1748>$field_1571]
			}
			^if(def $html || !def $field_28.field_1746){
				$d.field_768.[^d.field_768._count[]][
					$html
					$.field_1748[$m.field_1748]
					$.field_768[^hash::create[]]
				]
			}
		}
	}
}
$result[]
^if($field_1751){
	^if(def $html || $field_28.field_1746 ne remove){
		$field_175(!def $html && $field_28.field_1746 eq field_175)
		^d.i.inc[]
		$d.field_1554.[$d.i][${field_1571}$m.s<^if($field_175){!--}${m.field_1571}$m.field_1748^if(def $m.field_1749){^self.field_1754[$m.field_1749;$field_28]}$m.field_372^if($field_175){--}>]
		$result[^#02$d.i^#02]
	}
}
# Тестовый комментарий


@field_1753[field_768;field_1755][i]
$result(false)
$i(^field_768._count[])
^while($i){
	^i.dec[]
	^if($field_768.$i.field_1748 eq $field_1755){
		$result(true)
		^break[]
	}
}


@field_1750[field_768;field_1755][i;field_1748]
$result[]
$i(^field_768._count[])
^while($i){
	^i.dec[]
	$field_1748[$field_768.$i.field_1748]
	^field_768.delete[$i]
	^if($field_1748 eq $field_1755){
		^break[]
	}{
		$result[$result</$field_1748>]
	}
}
# Тестовый комментарий


@field_1754[text;field_28][s]
$text[ $text]
$text[^text.match[$self.p.field_1742;]{ ^if($field_28.method eq field_131){$match.1}{^match.1.lower[]}="$s[${match.2}${match.3}${match.4}]^if(def $s){$s[^s.replace[$self.p.field_1743]]^if(!def $match.2){$s[^s.replace[$self.p.field_810]]}^s.trim[]}"}]
$result[$text]
# Тестовый комментарий
