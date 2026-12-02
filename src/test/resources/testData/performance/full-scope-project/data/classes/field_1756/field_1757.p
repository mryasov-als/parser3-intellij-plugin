@CLASS
field_1757

@OPTIONS
locals

@auto[]
$self.field_1621[field_1758]
$self.field_661[field_1759]
$self.field_1760[test@example.com]
$self.field_1761[
	$.field_39(10)
	$.field_38(false)
	$.field_40[
		$.TestType_1762[application/json]
		$.TestType_1763[$self.field_661]
	]
]

$self.field_1764[
	$.[test@example.com][$.name[field_1765]]
	$.[test@example.com][$.name[field_1766]]
	$.[test@example.com][$.name[field_1767]]
	$.[test@example.com][$.name[field_1768]]
	$.[test@example.com][$.name[field_1769]]
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
]

@create[]

@field_33[field_28]
^if($field_28.field_31 eq 'TestType_32' || $field_28.field_31 eq 'DELETE'){
	^field_28.delete[field_34]
	^if($field_28.field_29){
		$field_28.field_29[^json:string[$field_28.field_29]]
	}
}
$f[^curl:load[$field_28]]
$result[^hash::create[]]
^if(def $f.text || $f.status != 1111){
	^try{
		$result[^json:parse[^taint[as-is][$f.text]]]
	}{
		^field_44[
			$.status($f.status)
			$.text[$f.text]
		]
	}
}

@field_1782[field_1783]
$options[^self.field_1784[field_1785/$field_1783/file]]
$options.mode[binary]
$options.field_39(1252)
^field_130[$options]
$result[^curl:load[$options]]


@field_283[uri]
$options[^self.field_1784[$uri]]
$result[^self.field_33[$options]]

@field_34[uri;field_28]
$options[^self.field_1784[$uri;$field_28]]
$options.field_34(1)
$result[^self.field_33[$options]]

@field_27[uri;field_28]
$options[^self.field_1784[$uri;$field_28]]
$options.field_31[TestType_32]
$result[^self.field_33[$options]]

@update[uri;field_28]
$result[^self.field_27[$uri;$field_28]]

@delete[uri;field_28]
$options[^self.field_1784[$uri;$field_28]]
$options.field_31[DELETE]
$result[^self.field_33[$options]]

@field_1786[data]
^if(def $data.title){$data.field_693[$data.title]}
^if(def $data.name){$data.field_693[$data.name]}
$result[
	$.field_1787[^self.field_1788[]]
	$.field_1789[^self.field_1790[]]
	$.id[]
]
$data.field_1791[^date::create($data.field_1791 - 1/24/60 * 2)]

$field_28[
	$.field_43[^data.field_1791.iso-string[]]
	$.end[^data.field_1792.iso-string[]]
	$.field_1793(true)
	$.field_1794[$result.field_1787]
	$.field_693[$data.field_693]
	$.field_1789[$result.field_1789]
	$.field_1795(true)
]

$field_87[^self.field_34[field_1796/$self.field_1760;^json:string[$field_28]]]
$result.id[$field_87.id]
$result.field_24[https://${self.field_1621}.field_1797.field_1205/$field_87.field_1789]
$result.response[$field_87]

^if(!$field_87.field_1798 || !$field_87.field_1798.field_1793){
	$field_1799[
		$.field_28[$field_28]
		$.result[$result]
	]
	^void:sql{insert into field_1800 set type = 'field_1797', data = '^taint[sql][^json:string[$field_1799]]'}
	^try{
		^use[/field_1801/field_1802/field_1803.p]
		^field_1804[]
	}{
		$field_46.field_348($env:REMOTE_ADDR ne 'test_address')
		^if($MAIN:field_1805.field_674 eq 'field_1806'){$field_46.field_348(false)}
	}
}


@field_1784[uri;field_1807]
$result[^hash::create[$self.field_1761]]
^if(def $field_1807){
	$result.field_29[$field_1807]
}
$result.field_24[^self.field_1808[$uri]]


@field_1808[uri]
$uri[^uri.trim[field_43;/]]
$result[https://${self.field_1621}.field_1797.field_1205/field_50/$uri]

@field_1790[field_633]
^if(!def $field_633){
	$field_633[^field_1809[1001;1253]]
}
$result($field_633)
^while(^int:sql{select count(*) from field_1810 where id = '$result'}){
	^result.inc[]
}
^void:sql{insert into field_1810 set id = '$result'}

@field_1788[]
$result[^self.field_1809[1254;1255]]

@field_1809[min;max]
$result(^math:random($max - $min) + $min)
