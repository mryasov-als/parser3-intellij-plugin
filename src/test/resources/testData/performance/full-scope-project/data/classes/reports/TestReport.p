@CLASS
TestReport

@OPTIONS
locals

@auto[]
$self.definitions[
	$.field_62[
		$.title[TestType_63 field_64]
		$.field_65(true)
		$.field_66(true)
	]
	$.field_67[
		$.title[TestType_68 field_69]
		$.type[list]
		$.field_65(true)
		$.field_66(true)
	]
	$.field_70[
		$.title[TestType_71 field_72]
		$.type[list]
		$.field_65(true)
		$.field_66(true)
	]
	$.field_73[
		$.title[TestType_74 field_75]
	]
	$.field_76[
		$.title[TestType_77 field_78 field_79]
		$.field_65(true)
	]
	$.field_80[
		$.title[TestType_81 field_82]
		$.field_65(true)
	]
]

@create[field_83]
$self.field_84[
	$.json[^hash::create[]]
]
^if(def $field_83){
	$self.json[$field_83]
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@SET_json[data]
$field_87[$data]
^if($data is 'string'){
	$f[^file::load[text;$data]]
	$field_87[^json:parse[^taint[as-is][$f.text]]]
}
$self.field_84.json[$field_87]

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@GET_json[]
$result[$self.field_84.json]

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@GET_hasSections[]
$result($self.json.field_98 && $self.json.field_98.definitions)
^if(!$result){^return[$result]}
$s[$self.json.field_98.definitions]
^self.definitions.foreach[k;v]{
	^if($v.field_65 && !^s.contains[$k]){
		$result(false)
		^return[$result]
	}
}

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_101[]
$result[]
^if($self.hasSections){
	$result[^self.field_102[1]]
}{
	$result[$self.json.field_98.field_98]
}

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_102[field_111]
$result[]
^self.definitions.foreach[id;data]{
	$text[$self.json.field_98.definitions.[$id]]
	$text[^text.trim[]]
	^continue(!def $text)
	^if($id eq 'field_70'){
		$result[$result^#0A<b>$data.title</b>]
	}{
		$result[$result^#0A^#0A<b>$data.title</b>]
	}
	^if($data.type ne 'list'){
		$result[$result^#0A^#0A$text]
	}{
		$result[${result}^#0A$text]
	}
}
$result[^result.trim[]]
^if(!def $field_111){
	$result[^result.match[\n][g]{<br />^#0A}]
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_118[text;field_111][locals]
$text[^taint[as-is][$text]]
^if(!def $field_111){
	$text[^text.match[\n][g]{<br />^#0A}]
}
$text[^text.match[</li><br />][field_119]{</li>}]
$text[^text.match[</ol><br />][field_119]{</ol>}]
$text[^text.match[<ol><br />][field_119]{<ol>}]
$result[$text]

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@GET_formattedSections[]
$field_87[^hash::create[$self.definitions]]
^field_87.foreach[id;data]{
	$data.html[$self.json.field_98.definitions.[$id]]
	^if(def $data.html && $data.type eq 'list'){
		$data.text[^self.field_122[$data.html]]
	}{
		$data.text[$data.html]
	}
}
$result[$field_87]

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_122[html]
$s[^html.match[^^<(ul|ol)>(.+?)</(ul|ol)>][i]{$match.2}]
$result[]
^s.match[<li(?:\s[^^>]*)?>(.+?)</li\s*>][field_119]{
	$result[$result^#0A$match.1]
}
$result[^result.trim[]]
